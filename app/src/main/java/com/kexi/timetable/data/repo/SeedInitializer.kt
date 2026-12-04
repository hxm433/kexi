package com.kexi.timetable.data.repo

import androidx.room.withTransaction
import com.kexi.timetable.data.db.AppDatabase
import com.kexi.timetable.data.db.entity.SemesterEntity
import com.kexi.timetable.data.db.entity.TimetableEntity
import com.kexi.timetable.data.prefs.SettingsStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** 首次启动播种：一个学期 + 一张课表。 */
internal class SeedInitializer(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore
) {
    private val semesterDao = db.semesterDao()
    private val timetableDao = db.timetableDao()
    private val sectionDao = db.sectionDao()

    /**
     * 首次启动只准备「容器」：一个学期 + 一张课表 + 默认节次方案。
     *
     * **不再塞示例课**：出厂包应该是干净的，用户第一次打开看到的是空态 + 「添加课程」，
     * 而不是四门他根本没选过的课（以前 seedCourses 会写入高数/大英/数据结构/物理实验）。
     *
     * ## 为什么整体包在事务里
     *
     * 这是典型的 check-then-act：「查表为空 → 建学期」。两个调用点会并发进来 ——
     * 冷启动时 `KexiApp.onCreate` 的 appScope 播种，以及用户立刻点导入时
     * `ImportRepository.env()` 的调用。不加事务时两者都读到空表，各插一个学期，
     * 库里就出现两个同名学期，`currentSemester()` 命中哪个全看查询顺序。
     * `withTransaction` 让这两条路径串行化，第二个进来时已经能看到第一个的结果。
     */
    suspend fun ensureSeeded() = db.withTransaction {
        // 已有学期就直接返回 null：不能覆盖用户当前选中的学期/课表指针。
        if (semesterDao.all().isNotEmpty()) return@withTransaction null
        val monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .minusWeeks(1)
        val semesterId = semesterDao.insert(
            SemesterEntity(
                name = computeSemesterName(LocalDate.now()),
                startEpochDay = monday.toEpochDay(),
                totalWeeks = 20
            )
        )
        val timetableId = timetableDao.insert(
            TimetableEntity(
                semesterId = semesterId,
                name = "我的课表",
                sortOrder = 0,
                schemeId = sectionDao.schemes().firstOrNull()?.id
            )
        )
        semesterId to timetableId
    }?.let { (semesterId, timetableId) ->
        // 只有「本次真的新建了」才写指针，且必须在事务提交之后。
        settingsStore.setCurrentSemester(semesterId)
        settingsStore.setCurrentTimetable(timetableId)
    }
}