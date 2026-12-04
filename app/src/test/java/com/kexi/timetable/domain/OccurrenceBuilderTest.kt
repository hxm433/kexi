package com.kexi.timetable.domain

import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.schedule.OccurrenceBuilder
import com.kexi.timetable.domain.time.WeekMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 「某一天有哪些课」的唯一入口，提醒、今日页全靠它。
 *
 * 这里的每条用例都对应一类真实数据：正常上课、停整天、停单课、调课、
 * 补课，以及**两张表的 id 撞号**（下面有一条专门守这个）。
 */
class OccurrenceBuilderTest {

    private val scheme = SectionScheme(
        id = 1, name = "默认", uniform = true,
        firstStartMinute = 8 * 60, sectionMinutes = 45, breakMinutes = 10, slotCount = 12
    )

    // 2026-09-07 是周一
    private val monday = LocalDate.of(2026, 9, 7)
    private val semester = Semester(
        id = 1, name = "2026 秋", startEpochDay = monday.toEpochDay(), totalWeeks = 20
    )

    private fun course(id: Long, name: String, slots: List<CourseSlot>) =
        CourseWithSlots(Course(id = id, timetableId = 1, name = name), slots)

    private fun slot(
        id: Long,
        courseId: Long,
        day: Int = 1,
        start: Int = 1,
        end: Int = 2,
        weeks: WeekMask = WeekMask.all(20)
    ) = CourseSlot(
        id = id, courseId = courseId, dayOfWeek = day,
        startSection = start, endSection = end, mask = weeks
    )

    @Test
    fun `正常周铺出当天的课`() {
        val courses = listOf(
            course(1, "高等数学", listOf(slot(11, 1, day = 1, start = 1, end = 2))),
            course(2, "大学物理", listOf(slot(12, 2, day = 2, start = 1, end = 2)))
        )
        val today = OccurrenceBuilder.buildForDate(monday, semester, courses, emptyList(), scheme)
        assertEquals(1, today.size)
        assertEquals("高等数学", today[0].name)
        assertEquals(8 * 60, today[0].startMinute)
    }

    @Test
    fun `周次掩码不含本周就不铺`() {
        val courses = listOf(
            course(1, "单周课", listOf(slot(11, 1, weeks = WeekMask.odd(20))))
        )
        // 第 1 周（周一）有课
        assertEquals(1, OccurrenceBuilder.buildForDate(monday, semester, courses, emptyList(), scheme).size)
        // 第 2 周（下周一）没有
        val next = monday.plusWeeks(1)
        assertEquals(0, OccurrenceBuilder.buildForDate(next, semester, courses, emptyList(), scheme).size)
    }

    @Test
    fun `停整天直接空`() {
        val courses = listOf(course(1, "高等数学", listOf(slot(11, 1))))
        val ex = listOf(
            DayException(timetableId = 1, dateEpochDay = monday.toEpochDay(), kind = DayException.KIND_CANCEL_DAY)
        )
        assertTrue(OccurrenceBuilder.buildForDate(monday, semester, courses, ex, scheme).isEmpty())
    }

    @Test
    fun `停单课只删那一段`() {
        val courses = listOf(
            course(1, "高等数学", listOf(slot(11, 1, start = 1, end = 2), slot(12, 1, start = 5, end = 6)))
        )
        val ex = listOf(
            DayException(
                timetableId = 1, dateEpochDay = monday.toEpochDay(),
                kind = DayException.KIND_CANCEL_COURSE, courseId = 1, courseTimeId = 11
            )
        )
        val today = OccurrenceBuilder.buildForDate(monday, semester, courses, ex, scheme)
        assertEquals(1, today.size)
        assertEquals(5, today[0].startSection)
    }

    /**
     * **两张表的 id 会撞号**：`course_time.id` 和 `course.id` 各自从 1 开始，
     * 停一门课（按 courseId=5）不能把「恰好 id 也是 5 的某个时段」一起删掉。
     */
    @Test
    fun `停课不会误删 id 撞号的时段`() {
        val courses = listOf(
            // 课程 5 的时段 id 是 51
            course(5, "被停的课", listOf(slot(51, 5))),
            // 课程 9 的时段 id 恰好是 5 —— 旧实现会把它一起删掉
            course(9, "不该被删的课", listOf(slot(5, 9, day = 1, start = 3, end = 4)))
        )
        val ex = listOf(
            DayException(
                timetableId = 1, dateEpochDay = monday.toEpochDay(),
                kind = DayException.KIND_CANCEL_COURSE, courseId = 5, courseTimeId = null
            )
        )
        val today = OccurrenceBuilder.buildForDate(monday, semester, courses, ex, scheme)
        assertEquals(1, today.size)
        assertEquals("不该被删的课", today[0].name)
    }

    @Test
    fun `调课在原日消失 在目标日出现`() {
        val courses = listOf(course(1, "高等数学", listOf(slot(11, 1, day = 1))))
        val wednesday = monday.plusDays(2)
        val ex = listOf(
            DayException(
                timetableId = 1, dateEpochDay = monday.toEpochDay(), kind = DayException.KIND_MOVE,
                courseId = 1, courseTimeId = 11,
                targetEpochDay = wednesday.toEpochDay(),
                targetStartSection = 5, targetEndSection = 6
            )
        )
        assertTrue(OccurrenceBuilder.buildForDate(monday, semester, courses, ex, scheme).isEmpty())
        val moved = OccurrenceBuilder.buildForDate(wednesday, semester, courses, ex, scheme)
        assertEquals(1, moved.size)
        assertEquals(5, moved[0].startSection)
        assertTrue(moved[0].isOverride)
    }

    @Test
    fun `补课出现在目标日`() {
        val courses = listOf(course(1, "高等数学", listOf(slot(11, 1, day = 1))))
        val saturday = monday.plusDays(5)
        val ex = listOf(
            DayException(
                timetableId = 1, dateEpochDay = monday.toEpochDay(), kind = DayException.KIND_ADD,
                courseId = 1, courseTimeId = 11,
                targetEpochDay = saturday.toEpochDay(),
                targetStartSection = 3, targetEndSection = 4
            )
        )
        val added = OccurrenceBuilder.buildForDate(saturday, semester, courses, ex, scheme)
        assertEquals(1, added.size)
        assertEquals(3, added[0].startSection)
        assertEquals(4, added[0].endSection)
    }

    @Test
    fun `当天多门课按开始时间排序`() {
        val courses = listOf(
            course(1, "下午课", listOf(slot(11, 1, start = 5, end = 6))),
            course(2, "上午课", listOf(slot(12, 2, start = 1, end = 2)))
        )
        val today = OccurrenceBuilder.buildForDate(monday, semester, courses, emptyList(), scheme)
        assertEquals(listOf("上午课", "下午课"), today.map { it.name })
    }
}
