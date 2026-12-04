package com.kexi.timetable.domain

import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.schedule.ConflictChecker
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「同一时段只能有一门课」的判定，保存课程、拖动调课、找空档全靠它。
 *
 * 这里守两类最容易写错的东西：**周次交集**（不同周不算冲突）
 * 和 **忽略范围**（编辑自己时不能跟自己冲突）。
 */
class ConflictCheckerTest {

    private fun cw(id: Long, name: String, vararg slots: CourseSlot) =
        CourseWithSlots(Course(id = id, timetableId = 1, name = name), slots.toList())

    private fun slot(
        id: Long, courseId: Long, day: Int, start: Int, end: Int,
        weeks: WeekMask = WeekMask.all(20)
    ) = CourseSlot(
        id = id, courseId = courseId, dayOfWeek = day,
        startSection = start, endSection = end, mask = weeks
    )

    @Test
    fun `同天同节同周才算重叠`() {
        val a = slot(1, 1, day = 1, start = 1, end = 2)
        assertTrue(ConflictChecker.overlaps(a, slot(2, 2, day = 1, start = 2, end = 3)))
        assertFalse(ConflictChecker.overlaps(a, slot(2, 2, day = 2, start = 1, end = 2)))
        assertFalse(ConflictChecker.overlaps(a, slot(2, 2, day = 1, start = 3, end = 4)))
    }

    @Test
    fun `周次不相交不算冲突`() {
        val odd = slot(1, 1, day = 1, start = 1, end = 2, weeks = WeekMask.odd(20))
        val even = slot(2, 2, day = 1, start = 1, end = 2, weeks = WeekMask.even(20))
        assertFalse(ConflictChecker.overlaps(odd, even))
        assertNull(ConflictChecker.find(listOf(cw(1, "A", odd), cw(2, "B", even)), listOf(even.copy(id = 0)), 2))
    }

    @Test
    fun `撞上了就报出对方课名与双方时段`() {
        val courses = listOf(cw(1, "高等数学", slot(11, 1, day = 1, start = 1, end = 2)))
        val conflict = ConflictChecker.find(
            courses, listOf(slot(0, 2, day = 1, start = 2, end = 3)), skipCourseId = 2
        )
        assertNotNull(conflict)
        assertEquals("高等数学", conflict!!.courseName)
        assertEquals(1, conflict.dayOfWeek)
        assertEquals(2, conflict.startSection)
        assertEquals(3, conflict.endSection)
        assertEquals(1, conflict.otherStart)
        assertEquals(2, conflict.otherEnd)
        val msg = conflict.message()
        // 提示必须能定位：星期 + 双方节次范围 + 课程名
        assertTrue(msg.contains("周一"))
        assertTrue(msg.contains("第 2-3 节"))
        assertTrue(msg.contains("高等数学"))
        assertTrue(msg.contains("第 1-2 节"))
    }

    @Test
    fun `编辑自己时不算跟自己冲突`() {
        val courses = listOf(cw(1, "高等数学", slot(11, 1, day = 1, start = 1, end = 2)))
        val conflict = ConflictChecker.find(
            courses, listOf(slot(11, 1, day = 1, start = 1, end = 2)), skipCourseId = 1
        )
        assertNull(conflict)
    }

    @Test
    fun `blockedWeeks 汇总目标格被占的周次`() {
        val courses = listOf(
            cw(1, "A", slot(11, 1, day = 1, start = 1, end = 2, weeks = WeekMask.of(1, 3, 5))),
            cw(2, "B", slot(12, 2, day = 1, start = 2, end = 3, weeks = WeekMask.of(2, 4)))
        )
        val blocked = ConflictChecker.blockedWeeks(courses, day = 1, start = 1, end = 2, excludeCourseId = 99)
        assertEquals(listOf(1, 2, 3, 4, 5), blocked.weeks())
    }

    @Test
    fun `blockedWeeks 排除自己`() {
        val courses = listOf(cw(1, "A", slot(11, 1, day = 1, start = 1, end = 2)))
        val blocked = ConflictChecker.blockedWeeks(courses, day = 1, start = 1, end = 2, excludeCourseId = 1)
        assertTrue(blocked.isEmpty())
    }

    @Test
    fun `没有冲突时找空档返回原地`() {
        val courses = listOf(cw(1, "A", slot(11, 1, day = 1, start = 1, end = 2)))
        val shift = ConflictChecker.findFreeShift(courses, courses[0].slots, maxSection = 12, skipCourseId = 1)
        assertEquals(0 to 0, shift)
    }

    @Test
    fun `撞上了就往后挪`() {
        // 1-2 被占，待放 1-2：挪 1 节变 2-3 仍相交，挪 2 节变 3-4 才空
        val occupied = cw(1, "占位", slot(11, 1, day = 1, start = 1, end = 2))
        val moving = slot(12, 2, day = 1, start = 1, end = 2)
        val shift = ConflictChecker.findFreeShift(listOf(occupied), listOf(moving), maxSection = 12, skipCourseId = 2)
        assertNotNull(shift)
        val (dayDelta, secDelta) = shift!!
        assertEquals(0, dayDelta)
        assertEquals(2, secDelta)
    }

    @Test
    fun `整周排满返回 null`() {
        // 每天 1-12 节全占满
        val courses = (1..7).map { d ->
            cw(d.toLong(), "第${d}天", slot(d * 100L, d.toLong(), day = d, start = 1, end = 12))
        }
        val moving = slot(0, 99, day = 1, start = 1, end = 2)
        assertNull(ConflictChecker.findFreeShift(courses, listOf(moving), maxSection = 12, skipCourseId = 99))
    }

    @Test
    fun `靠后的日子不会挪出七天之外`() {
        // 周日有课，往后挪天会越界，只能靠挪节次解决
        val occupied = cw(1, "占位", slot(11, 1, day = 7, start = 1, end = 2))
        val moving = slot(12, 2, day = 7, start = 1, end = 2)
        val shift = ConflictChecker.findFreeShift(listOf(occupied), listOf(moving), maxSection = 12, skipCourseId = 2)
        assertNotNull(shift)
        assertEquals(0, shift!!.first)   // 不能跨到第 8 天
        assertTrue(shift.second >= 2)
    }
}
