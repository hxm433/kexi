package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导入落库前的冲突判定。
 *
 * 这是「同一时段只能有一门课」的最后一道闸：以前只查草稿之间，
 * 先导一份、再导一份就会叠在一起。这里把两类冲突都钉死：
 * 与库内已有课程、以及勾选的草稿彼此之间。
 */
class ImportConflictsTest {

    private fun course(name: String, day: Int, start: Int, end: Int, weeks: WeekMask = WeekMask.all(20)) =
        CourseWithSlots(
            Course(id = 1, timetableId = 1, name = name),
            listOf(
                CourseSlot(
                    id = 1, courseId = 1, dayOfWeek = day,
                    startSection = start, endSection = end, mask = weeks
                )
            )
        )

    private fun draft(name: String, day: Int, start: Int, end: Int, weeks: IntProgression = 1..20) =
        CourseDraft(
            name = name, dayOfWeek = day, startSection = start, endSection = end,
            weeks = weeks.toList()
        )

    @Test
    fun `与库内已有课程重叠要报出双方课名与时段`() {
        val existing = listOf(course("高等数学", day = 1, start = 1, end = 2))
        val conflicts = findImportConflicts(existing, listOf(draft("离散数学", day = 1, start = 1, end = 3)))
        assertEquals(1, conflicts.size)
        val c = conflicts[0]
        assertEquals("离散数学", c.incoming)
        assertEquals("高等数学", c.other)
        assertEquals(1, c.dayOfWeek)
        assertEquals(1, c.startSection)
        assertEquals(3, c.endSection)
        assertEquals(1, c.otherStart)
        assertEquals(2, c.otherEnd)
        val msg = c.message()
        assertTrue(msg.contains("离散数学"))
        assertTrue(msg.contains("高等数学"))
        assertTrue(msg.contains("周一"))
        assertTrue(msg.contains("第 1-3 节"))
        assertTrue(msg.contains("第 1-2 节"))
    }

    @Test
    fun `周次不相交不算冲突`() {
        val existing = listOf(course("高等数学", day = 1, start = 1, end = 2, weeks = WeekMask.odd(20)))
        val conflicts = findImportConflicts(existing, listOf(draft("离散数学", day = 1, start = 1, end = 3, weeks = 2..20 step 2)))
        assertTrue(conflicts.isEmpty())
    }

    @Test
    fun `不同天不算冲突`() {
        val existing = listOf(course("高等数学", day = 1, start = 1, end = 2))
        val conflicts = findImportConflicts(existing, listOf(draft("离散数学", day = 2, start = 1, end = 3)))
        assertTrue(conflicts.isEmpty())
    }

    @Test
    fun `勾选的草稿彼此重叠也要拦`() {
        val conflicts = findImportConflicts(
            emptyList(),
            listOf(
                draft("课程A", day = 3, start = 5, end = 6),
                draft("课程B", day = 3, start = 6, end = 7)
            )
        )
        assertEquals(1, conflicts.size)
        assertEquals("课程A", conflicts[0].incoming)
        assertEquals("课程B", conflicts[0].other)
    }

    @Test
    fun `完全错开时没有冲突`() {
        val existing = listOf(course("高等数学", day = 1, start = 1, end = 2))
        val conflicts = findImportConflicts(
            existing,
            listOf(
                draft("离散数学", day = 1, start = 3, end = 4),
                draft("大学英语", day = 2, start = 1, end = 2)
            )
        )
        assertTrue(conflicts.isEmpty())
    }

    @Test
    fun `与库内课程冲突要带草稿下标和短提示`() {
        val existing = listOf(course("高等数学", day = 1, start = 1, end = 2))
        val drafts = listOf(
            draft("离散数学", day = 3, start = 1, end = 2),
            draft("大学英语", day = 1, start = 2, end = 3)
        )
        val conflict = findImportConflicts(existing, drafts).single()
        assertEquals(1, conflict.incomingIndex)
        assertEquals(-1, conflict.otherIndex)
        assertTrue(conflict.shortMessage().contains("高等数学"))
        assertTrue(conflict.shortMessage().contains("第 1-2 节"))
        assertFalse(conflict.shortMessage().contains("本批"))
    }

    @Test
    fun `草稿互撞要同时标出双方下标`() {
        val conflicts = findImportConflicts(
            emptyList(),
            listOf(
                draft("课程A", day = 3, start = 5, end = 6),
                draft("课程B", day = 3, start = 6, end = 7)
            )
        )
        val c = conflicts.single()
        assertEquals(0, c.incomingIndex)
        assertEquals(1, c.otherIndex)
        assertTrue(c.shortMessage().startsWith("与本批「课程B」"))
    }

    @Test
    fun `跳过冲突项只取消指定下标`() {
        val schedule = ParsedSchedule(
            drafts = listOf(
                draft("课程A", day = 1, start = 1, end = 2).copy(selected = true),
                draft("课程B", day = 1, start = 2, end = 3).copy(selected = true),
                draft("课程C", day = 2, start = 1, end = 2).copy(selected = true)
            )
        )
        val after = schedule.deselect(setOf(1))
        assertTrue(after.drafts[0].selected)
        assertFalse(after.drafts[1].selected)
        assertTrue(after.drafts[2].selected)
    }
}
