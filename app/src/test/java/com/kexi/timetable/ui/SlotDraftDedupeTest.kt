package com.kexi.timetable.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 时段草稿去重。
 *
 * ## 缺陷来源
 *
 * 课程编辑面板打开时会预置一个时段：
 * ```kotlin
 * if (isEmpty()) add(SlotDraft(day, start, start + 1, "1-16"))
 * ```
 * 用户如果没注意到已经有了一条、又点了「+ 添加时段」，就得到两条完全相同的草稿。
 *
 * 实测后果（模拟器）：保存后 `course_time` 表里出现两行 1-2 节记录，
 * 课表周视图上同一位置叠两个半透明色块，课程详情页把「周一 1-2 节」连列两遍。
 *
 * ## 判重口径
 *
 * 判重键 = 星期 + 起节 + 止节 + 周次 + 教师覆盖 + 教室覆盖。
 * 教师/教室不同的**不算重复** —— 「同一节课分两段上、老师不同」是合法场景，
 * 一律去重会把这种场景误杀。
 */
class SlotDraftDedupeTest {

    private fun draft(
        day: Int = 1, start: Int = 1, end: Int = 2, weeks: String = "1-16",
        teacher: String = "", room: String = ""
    ) = SlotDraft(day, start, end, weeks, teacher, room)

    @Test
    fun `完全相同的草稿只保留一条`() {
        val r = dedupeSlotDrafts(listOf(draft(), draft()))
        assertEquals("两条一模一样的应合并成一条", 1, r.size)
    }

    @Test
    fun `三条相同也只留一条`() {
        val r = dedupeSlotDrafts(listOf(draft(), draft(), draft()))
        assertEquals(1, r.size)
    }

    @Test
    fun `不同星期不算重复`() {
        val r = dedupeSlotDrafts(listOf(draft(day = 1), draft(day = 2)))
        assertEquals(2, r.size)
    }

    @Test
    fun `不同节次不算重复`() {
        val r = dedupeSlotDrafts(listOf(draft(start = 1, end = 2), draft(start = 3, end = 4)))
        assertEquals(2, r.size)
    }

    @Test
    fun `不同周次不算重复`() {
        val r = dedupeSlotDrafts(listOf(draft(weeks = "1-8"), draft(weeks = "9-16")))
        assertEquals(2, r.size)
    }

    /** 同一节课拆两段、老师不同 —— 合法场景，不能合并。 */
    @Test
    fun `教师不同不算重复`() {
        val r = dedupeSlotDrafts(listOf(draft(teacher = "张"), draft(teacher = "李")))
        assertEquals(2, r.size)
    }

    /** 同理，教室不同也不能合并。 */
    @Test
    fun `教室不同不算重复`() {
        val r = dedupeSlotDrafts(listOf(draft(room = "A101"), draft(room = "B202")))
        assertEquals(2, r.size)
    }

    /** 首尾空格不应导致误判为不同（用户手输常有空格）。 */
    @Test
    fun `教师两端空格不影响判重`() {
        val r = dedupeSlotDrafts(listOf(draft(teacher = "张"), draft(teacher = " 张 ")))
        assertEquals("两端空格应视为同一人", 1, r.size)
    }

    @Test
    fun `保留原始顺序`() {
        val input = listOf(
            draft(day = 3, start = 5, end = 6),
            draft(day = 1, start = 1, end = 2),
            draft(day = 3, start = 5, end = 6)   // 重复
        )
        val r = dedupeSlotDrafts(input)
        assertEquals(2, r.size)
        assertEquals("第一条应仍是 day=3", 3, r[0].day)
        assertEquals("第二条应仍是 day=1", 1, r[1].day)
    }

    @Test
    fun `空列表安全`() {
        assertEquals(0, dedupeSlotDrafts(emptyList()).size)
    }

    @Test
    fun `单条不变`() {
        val one = draft()
        assertEquals(listOf(one), dedupeSlotDrafts(listOf(one)))
    }
}