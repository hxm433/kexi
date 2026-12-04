package com.kexi.timetable.ui.schedule

import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 周视图的纯函数：点空白格换算节次、灰块跳周、同格重叠兜底。
 *
 * 这些都是「用户点了要有反应 / 同格不能叠」的关键路径，边界必须钉死。
 */
class ScheduleBlocksTest {

    @Test
    fun `点格子顶部落在第 1 节`() {
        assertEquals(1, sectionAtY(0f, 168f, 12))
        assertEquals(1, sectionAtY(100f, 168f, 12))
    }

    @Test
    fun `越过一格落在下一节`() {
        assertEquals(2, sectionAtY(168f, 168f, 12))
        assertEquals(2, sectionAtY(200f, 168f, 12))
        assertEquals(3, sectionAtY(337f, 168f, 12))
    }

    @Test
    fun `点到最底部夹到最后一节`() {
        assertEquals(12, sectionAtY(5000f, 168f, 12))
    }

    @Test
    fun `异常入参不崩`() {
        assertEquals(1, sectionAtY(300f, 0f, 12))
        assertEquals(1, sectionAtY(300f, 168f, 0))
    }

    @Test
    fun `灰块跳周_优先往后`() {
        val mask = WeekMask.of(2..2) or WeekMask.of(4..4) or WeekMask.of(6..6)
        assertEquals(4, nearestWeekOf(mask, 3))
        assertEquals(2, nearestWeekOf(mask, 1))
        assertEquals(4, nearestWeekOf(mask, 4))
    }

    @Test
    fun `灰块跳周_都过去了跳到最后一次`() {
        val mask = WeekMask.of(1..4)
        assertEquals(4, nearestWeekOf(mask, 9))
    }

    @Test
    fun `灰块跳周_空掩码返回 null`() {
        assertNull(nearestWeekOf(WeekMask.NONE, 3))
    }

    // ── 同格只保留先出现的一块 ──────────────────────────────────────────
    // 业务层 enforceNoOverlap 已拦住写入；渲染层只是兜底：
    // 万一还有同一格重叠的脏数据，宁可少画一门，也不叠在一起。

    private fun courseWithSlots(id: Long, vararg slots: CourseSlot) = CourseWithSlots(
        course = Course(id = id, timetableId = 1L, name = "课$id"),
        slots = slots.toList()
    )

    private fun slot(
        id: Long,
        courseId: Long,
        start: Int,
        end: Int,
        weeks: IntRange = 1..16
    ) = CourseSlot(
        id = id,
        courseId = courseId,
        dayOfWeek = 1,
        startSection = start,
        endSection = end,
        mask = WeekMask.of(weeks)
    )

    @Test
    fun `同格重叠只保留先出现的一块`() {
        // courseId 1 先出现，与它完全重叠的 courseId 2 必须被丢弃
        val out = buildWeekBlocks(
            courses = listOf(
                courseWithSlots(1L, slot(1L, 1L, 1, 2)),
                courseWithSlots(2L, slot(2L, 2L, 1, 2))
            ),
            week = 1
        )
        assertEquals(1, out.current[1]!!.size)
        assertEquals(1L, out.current[1]!![0].courseId)
    }

    @Test
    fun `同格周次不相交则两块都保留`() {
        // 两块节次相同但周次不重叠：第 1 周只该看到前者，后者进灰块，谁都不丢
        val out = buildWeekBlocks(
            courses = listOf(
                courseWithSlots(1L, slot(1L, 1L, 1, 2, weeks = 1..8)),
                courseWithSlots(2L, slot(2L, 2L, 1, 2, weeks = 9..16))
            ),
            week = 1
        )
        assertEquals(1, out.current[1]!!.size)
        assertEquals(1L, out.current[1]!![0].courseId)
        assertEquals(1, out.other[1]!!.size)
        assertEquals(2L, out.other[1]!![0].courseId)
    }
}