package com.kexi.timetable.data.repo

import com.kexi.timetable.core.log.DiagLog
import com.kexi.timetable.data.db.AppDatabase
import com.kexi.timetable.data.prefs.SettingsStore
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.SectionSlot
import com.kexi.timetable.domain.schedule.ConflictChecker
import com.kexi.timetable.domain.schedule.CourseWithSlots
import kotlinx.coroutines.flow.first

/** 数据清洗 / 历史修复：同格重叠去重与旧节次方案迁移。 */
internal class DataCleaner(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore
) {
    private val semesterDao = db.semesterDao()
    private val timetableDao = db.timetableDao()
    private val sectionDao = db.sectionDao()
    private val courseDao = db.courseDao()

    /**
     * 幂等清洗：同一课表里同天、节次相交、周次有交集的多个时段，只保留先出现的一条。
     *
     * 用户要求「一个时段只能有一门课」。写入路径已由 [OverlapGuard] 拦住，
     * 这里处理**旧版本遗留**的脏数据（当时还没有护栏）。保留顺序按课程 createdAt、
     * 时段 id 升序 —— 与备份恢复时「保留先出现的」策略一致。
     * 没有重叠时是 no-op；每次启动跑一次，代价是一次全表读。
     *
     * @return 被删除的时段条数（用于日志与自检）
     */
    suspend fun dedupeOverlappingSlots(): Int {
        var removed = 0
        // TimetableDao 只有按学期查询、没有全表 all()，这里组合出「所有课表」，
        // 不新增多余的 DAO 方法。
        val timetables = semesterDao.all().flatMap { timetableDao.bySemester(it.id) }
        for (t in timetables) {
            val byDay = HashMap<Int, ArrayList<CourseSlot>>()
            // coursesOf 的底层查询已是 ORDER BY createdAt ASC，返回顺序即「老课在前」，
            // 无需再排序（Course 领域模型没有 createdAt 字段可供比较）。
            for (c in coursesOf(t.id)) {
                for (s in c.slots.sortedBy { it.id }) {
                    val kept = byDay.getOrPut(s.dayOfWeek) { ArrayList() }
                    if (kept.any { ConflictChecker.overlaps(it, s) }) {
                        courseDao.deleteTime(s.id)
                        removed++
                    } else {
                        kept += s
                    }
                }
            }
        }
        if (removed > 0) {
            DiagLog.info(REPO_TAG, "清洗同格重叠时段 $removed 条（同格只保留一门课）")
        }
        return removed
    }

    /**
     * 把历史遗留的节次方案修正为「上午 / 下午 / 晚上三段各自起排」。
     *
     * ## 为什么要修
     *
     * 1.28 及更早的默认方案有两种历史形态：
     *  - `uniform = true`（从 08:00 一路连排）→ 第 5 节落在 11:40，下午第一节课排在中午；
     *  - 插过午休的库里有 `KIND_BREAK` 记录（午休占一个节次编号）。
     *
     * 后者的破坏性更大：BREAK 占用了 idx 之后，周视图会多渲染一行「午休」，
     * 而课节编号变成 1,2,3,4,6,7…（跳号）。渲染按 `cellH * (idx - 1)` 定位，
     * 跳号会让所有课程块与网格错位 —— 用户看到的是「课表整体错位 + 中间多一行午休」。
     *
     * ## 判据（幂等，只修该修的）
     *
     * - 含任何非课节时段（BREAK）→ 重建
     * - `uniform = true` 或 `slots` 为空（说明从未显式落过时间，即旧连排）→ 重建
     * - 已是显式 slots 且无 BREAK → **不动**（用户可能手工调过个别节次时间）
     *
     * 重建会保留方案 id / 名称，并沿用当前的上午、下午节数设置，
     * 因此课程对节次的引用（startSection/endSection）不需要改动。
     */
    suspend fun repairLegacySchemes() {
        val st = settingsStore.flow.first()
        val all = schemes()
        if (all.isEmpty()) return
        for (s in all) {
            val slots = s.effectiveSlots()
            val hasBreak = slots.any { it.kind != SectionSlot.KIND_SECTION }
            val neverLaidOut = s.uniform || s.slots.isEmpty()
            if (!hasBreak && !neverLaidOut) continue

            val total = s.slotCount.coerceAtLeast(1)
            val morning = st.morningCount.coerceIn(0, total)
            val afternoon = st.afternoonCount.coerceIn(0, total - morning)
            val evening = (total - morning - afternoon).coerceAtLeast(0)
            val rebuilt = SectionScheme.grouped(
                morningCount = morning,
                afternoonCount = afternoon,
                eveningCount = evening,
                sectionMinutes = s.sectionMinutes,
                breakMinutes = s.breakMinutes,
                morningStart = st.morningStartMinute,
                afternoonStart = st.afternoonStartMinute,
                eveningStart = st.eveningStartMinute
            ).copy(id = s.id, name = s.name)
            saveScheme(rebuilt)
            DiagLog.info(
                REPO_TAG,
                "节次方案「${s.name}」已迁移为三段起排" +
                    "（原 BREAK=${slots.count { it.kind != SectionSlot.KIND_SECTION }}，" +
                    "uniform=${s.uniform}，slots=${s.slots.size}）"
            )
        }
    }

    private suspend fun coursesOf(timetableId: Long): List<CourseWithSlots> =
        courseDao.withTimes(timetableId).map { rel ->
            CourseWithSlots(rel.course.toDomain(), rel.times.map { it.toDomain() })
        }

    private suspend fun schemes(): List<SectionScheme> =
        sectionDao.schemes().map { e -> e.toDomain(sectionDao.slots(e.id).map { it.toDomain() }) }

    private suspend fun saveScheme(scheme: SectionScheme) {
        sectionDao.updateScheme(scheme.toEntity())
        sectionDao.replaceSlots(scheme.id, scheme.effectiveSlots().map { it.toEntity(scheme.id) })
    }
}