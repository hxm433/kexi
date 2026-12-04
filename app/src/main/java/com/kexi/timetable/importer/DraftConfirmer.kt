package com.kexi.timetable.importer

import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.importer.parser.GenericFieldScorer

/**
 * 草稿 → 落库计划 + 冲突检查。
 *
 * 只负责把用户勾选的草稿整理成「一次可提交的批次」：
 * 先跟**已有课表**比对冲突，再按课名合并、组装 Course / CourseSlot。
 * 真正的提交（`repo.commitImportBatch`）留在门面 [ImportRepository.confirm]，
 * 这样「批次与课程同一事务」的原子性护栏仍锁在门面上。
 */
internal class DraftConfirmer(private val repo: KexiRepository) {

    /**
     * 落库前的冲突检查 + 分组规划。
     *
     * 返回 [PreparedImport]；调用方拿它一次提交，不允许再退回逐门写入。
     */
    suspend fun prepare(
        schedule: ParsedSchedule,
        selected: Set<Int>,
        /**
         * 调试入口用：允许写入重叠数据，用来复现「旧版本留下的重叠课表」。
         * 正式链路永远是 false —— 同一时段只允许一门课。
         */
        allowConflicts: Boolean = false
    ): PreparedImport {
        // 同一门课、同一天、同节次、同周次的重复行先去掉：这是表格里重复渲染，
        // 不是两门课，不能拿去当「冲突」拦下来。
        val picked = schedule.drafts
            .filterIndexed { i, _ -> i in selected }
            .distinctBy { "${it.name}|${it.dayOfWeek}|${it.startSection}|${it.endSection}|${it.mask.bits}" }
        if (picked.isEmpty()) error("没有勾选任何课程")
        val semester = repo.currentSemester() ?: error("还没有学期")
        val timetable = repo.currentTimetable(semester.id) ?: error("还没有课表")

        // 落库前必须和**已有课表**比对：只查草稿之间的话，「先导一份再导一份」
        // 就会把两门课塞进同一格（用户反馈的「同一时间段两种课程叠加」）。
        if (!allowConflicts) {
            val conflicts = findImportConflicts(repo.coursesOf(timetable.id), picked)
            if (conflicts.isNotEmpty()) {
                val head = conflicts.take(3).joinToString("\n") { it.message() }
                val more = if (conflicts.size > 3) "\n…另有 ${conflicts.size - 3} 处冲突" else ""
                error("$head$more\n请取消勾选冲突的课程，或先调整已有课程的时间。本次没有保存任何课程。")
            }
        }

        val grouped = LinkedHashMap<String, MutableList<CourseDraft>>()
        for (d in picked) grouped.getOrPut(d.name) { ArrayList() }.add(d)

        // 先把「批次记录 + 全部课程与时段」在内存里算好，再一次性原子提交。
        //
        // 原实现是「建批次 → 循环 saveCourseInBatch（每门各自一个事务）」：
        // 第 K 门失败时前 K-1 门已提交，而界面提示「导入失败」——
        // 用户以为没导进去，实际课表已经被改了一半；批次记录的 courseCount 也和
        // 真实入库数对不上。现在批次与课程在同一个事务里，失败即全部回滚。
        val planned = ArrayList<Pair<Course, List<CourseSlot>>>(grouped.size)
        // 分组内多条草稿的字段分合并结论（课名 → 字段分）。落库后的课程只保留合并值，
        // 这里是唯一能说清「这个教师/教室是怎么定下来的」的记录。
        val mergedFieldScores = LinkedHashMap<String, Map<DraftField, FieldScore>>()
        var slotCount = 0
        for ((name, group) in grouped) {
            mergedFieldScores[name] = mergeFieldScores(group)
            val teacher = group.map { it.teacher }.filter { it.isNotBlank() }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
            val room = group.map { it.room }.filter { it.isNotBlank() }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
            val course = Course(
                timetableId = timetable.id,
                name = name,
                teacher = teacher,
                room = room
            )
            val slots = group.map { d ->
                CourseSlot(
                    dayOfWeek = d.dayOfWeek,
                    startSection = d.startSection,
                    endSection = d.endSection,
                    mask = d.mask,
                    teacherOverride = d.teacher.takeIf { it.isNotBlank() && it != teacher },
                    roomOverride = d.room.takeIf { it.isNotBlank() && it != room }
                )
            }.distinctBy { it.dayOfWeek to it.startSection to it.endSection to it.mask.bits }
            slotCount += slots.size
            planned += course to slots
        }

        return PreparedImport(
            courseCount = grouped.size,
            slotCount = slotCount,
            skipped = schedule.drafts.size - picked.size,
            planned = planned,
            mergedFieldScores = mergedFieldScores
        )
    }

    /**
     * 合并一组（同一门课）草稿的字段分。
     *
     * 单条时没有「合并」发生，原样保留解析器给的分。多条时按证据来源分两类：
     * - **课程级单值字段**（课名/星期/节次/周次）：分组键已经保证组内相同，
     *   多条独立解析结果互相印证 → 升到 [GenericFieldScorer.structural]（原分更高则保留）；
     * - **教师/教室**：落库取「多数」，差异由 slot 覆盖兜住。多数唯一 → 结构一致；
     *   票数打平说明两个来源真的冲突，按「保留先到的」处理 → 降为推断并写明冲突。
     */
    private fun mergeFieldScores(group: List<CourseDraft>): Map<DraftField, FieldScore> {
        if (group.size == 1) return group.first().fieldScores

        val out = LinkedHashMap<DraftField, FieldScore>()
        for (field in CONFIRMED_FIELDS) {
            val original = group.firstNotNullOfOrNull { it.fieldScores[field] } ?: continue
            out[field] = stronger(original, GenericFieldScorer.structural())
        }
        mergeMajority(out, DraftField.TEACHER, group.map { it.teacher })
        mergeMajority(out, DraftField.ROOM, group.map { it.room })
        return out
    }

    private fun mergeMajority(out: MutableMap<DraftField, FieldScore>, field: DraftField, values: List<String>) {
        val counts = values.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
        if (counts.isEmpty()) return
        val top = counts.values.max()
        val winners = counts.filterValues { it == top }.keys
        out[field] = if (winners.size > 1) {
            // 两个取值票数相同 → 落库保留先到的那个，属于「多来源冲突」，用户必须看一眼
            GenericFieldScorer.inferred().copy(note = "多来源冲突：${winners.joinToString("/")}")
        } else {
            GenericFieldScorer.structural()
        }
    }

    private fun stronger(a: FieldScore, b: FieldScore): FieldScore = if (a.score >= b.score) a else b

    suspend fun undo(batchId: Long) = repo.undoBatch(batchId)
}

/**
 * [DraftConfirmer.prepare] 的产出：可直接交给 `repo.commitImportBatch` 的一次性计划。
 */
internal data class PreparedImport(
    val courseCount: Int,
    val slotCount: Int,
    val skipped: Int,
    val planned: List<Pair<Course, List<CourseSlot>>>,
    /** 课名 → 分组合并后的字段分（含「取多数/冲突」结论）。 */
    val mergedFieldScores: Map<String, Map<DraftField, FieldScore>> = emptyMap()
)

/** 组内必然是同一个值的字段（分组键已把它们固定住）。 */
private val CONFIRMED_FIELDS = listOf(
    DraftField.NAME, DraftField.DAY, DraftField.SECTIONS, DraftField.WEEKS
)