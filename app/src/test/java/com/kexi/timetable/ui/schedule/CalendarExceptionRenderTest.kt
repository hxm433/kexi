package com.kexi.timetable.ui.schedule

import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 周视图必须渲染例外日（停课 / 调课 / 补课）。
 *
 * ## 历史缺陷
 *
 * `buildWeekBlocks` 原来只遍历 `courses[].slots[]`，`ScheduleScreen` 也**没有**
 * `exceptions` 参数。结果是：在今日页把周三的课调到周五 → 今日页对 → 周视图里
 * 周三还是那门课、周五什么都没有。调课在周视图完全不可见。
 *
 * 本测试锁住三条：
 *  1. 停单课：原位置不画；
 *  2. 调课：原位置消失、目标位置出现；
 *  3. 补课：目标位置出现，且不受原课时段是否存在的限制。
 */
class CalendarExceptionRenderTest {

    private val semesterStart = 20_000L  // 任意周一

    private fun course(id: Long, name: String) = Course(
        id = id, timetableId = 1, name = name, teacher = "张老师", room = "教三201",
        note = "", category = 0, colorArgb = 0, credit = 0f, starred = false, reminderLead = null
    )

    private fun slot(id: Long, courseId: Long, day: Int, start: Int, end: Int, mask: WeekMask) =
        CourseSlot(
            id = id, courseId = courseId, dayOfWeek = day,
            startSection = start, endSection = end, mask = mask
        )

    /** 第 1 周周三 5-6 节。 */
    private fun wednesdayCourse() = CourseWithSlots(
        course(1, "电磁学"),
        listOf(slot(10, 1, day = 3, start = 5, end = 6, mask = WeekMask.of(1..16)))
    )

    private fun build(
        courses: List<CourseWithSlots>,
        exceptions: List<DayException>,
        week: Int = 1
    ): WeekBlocks {
        val wx = weekExceptions(exceptions, courses, week, semesterStart, totalWeeks = 20)
        return buildWeekBlocks(courses, week, wx)
    }

    @Test
    fun `无例外时原样渲染`() {
        val wb = build(listOf(wednesdayCourse()), emptyList())
        assertEquals(1, wb.of(3, ghost = false).size)
        assertEquals("电磁学", wb.of(3, ghost = false)[0].name)
        assertTrue(wb.of(5, ghost = false).isEmpty())
    }

    @Test
    fun `停单课_原位置不再渲染`() {
        // 第 1 周周三 = semesterStart + 2
        val ex = DayException(
            timetableId = 1, dateEpochDay = semesterStart + 2,
            kind = DayException.KIND_CANCEL_COURSE,
            courseId = 1, courseTimeId = 10
        )
        val wb = build(listOf(wednesdayCourse()), listOf(ex))
        assertTrue("被停掉的时段不该再画", wb.of(3, ghost = false).isEmpty())
    }

    @Test
    fun `调课_原位置消失且目标位置出现`() {
        // 周三 → 周五（semesterStart + 4），节次 5-6 → 7-8
        val ex = DayException(
            timetableId = 1, dateEpochDay = semesterStart + 2,
            kind = DayException.KIND_MOVE,
            courseId = 1, courseTimeId = 10,
            targetEpochDay = semesterStart + 4,
            targetStartSection = 7, targetEndSection = 8
        )
        val wb = build(listOf(wednesdayCourse()), listOf(ex))

        assertTrue("调走后周三不该再有这门课", wb.of(3, ghost = false).isEmpty())
        val fri = wb.of(5, ghost = false)
        assertEquals("周五应出现 1 块", 1, fri.size)
        assertEquals("电磁学", fri[0].name)
        assertEquals(7, fri[0].start)
        assertEquals(8, fri[0].end)
    }

    @Test
    fun `补课_即使原时段不存在也能画出`() {
        // courseTimeId 指向一个不存在的时段 —— 旧备份里的悬空引用就是这种
        val ex = DayException(
            timetableId = 1, dateEpochDay = semesterStart,
            kind = DayException.KIND_ADD,
            courseId = 1, courseTimeId = 999,
            targetEpochDay = semesterStart + 5,
            targetStartSection = 3, targetEndSection = 4
        )
        val wb = build(listOf(wednesdayCourse()), listOf(ex))
        val sat = wb.of(6, ghost = false)
        assertEquals("周六应出现补课块", 1, sat.size)
        assertEquals(3, sat[0].start)
        assertEquals(4, sat[0].end)
    }

    @Test
    fun `停整天_当天全部不画`() {
        val ex = DayException(
            timetableId = 1, dateEpochDay = semesterStart + 2,
            kind = DayException.KIND_CANCEL_DAY
        )
        val wb = build(listOf(wednesdayCourse()), listOf(ex))
        assertTrue("整天停课，周三不该有任何块", wb.of(3, ghost = false).isEmpty())
    }

    @Test
    fun `例外在其他周时不生效`() {
        val ex = DayException(
            timetableId = 1, dateEpochDay = semesterStart + 2,
            kind = DayException.KIND_CANCEL_COURSE,
            courseId = 1, courseTimeId = 10
        )
        // 第 2 周：例外是第 1 周的周三，不该影响第 2 周
        val wb = build(listOf(wednesdayCourse()), listOf(ex), week = 2)
        assertEquals("第 2 周周三照常上课", 1, wb.of(3, ghost = false).size)
    }

    @Test
    fun `停单课不会误删同 id 的另一门课`() {
        // courseId=5 与 slotId=5 撞号：停「时段 5」不能把「课程 5」一起停掉
        val cA = CourseWithSlots(course(5, "课程五"), listOf(
            slot(50, 5, day = 3, start = 1, end = 2, mask = WeekMask.of(1..16))
        ))
        val cB = CourseWithSlots(course(6, "课程六"), listOf(
            slot(5, 6, day = 3, start = 5, end = 6, mask = WeekMask.of(1..16))
        ))
        val ex = DayException(
            timetableId = 1, dateEpochDay = semesterStart + 2,
            kind = DayException.KIND_CANCEL_COURSE,
            courseId = 6, courseTimeId = 5
        )
        val wb = build(listOf(cA, cB), listOf(ex))
        val wed = wb.of(3, ghost = false)
        assertEquals("只剩课程五", 1, wed.size)
        assertEquals("课程五", wed[0].name)
    }
}