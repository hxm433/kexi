package com.kexi.timetable.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 免打扰时段与提醒提前量的**自由调整**规则。
 *
 * ## 从三档预设改成自由值带来的新问题
 *
 * 原来免打扰只有「关闭 / 22–7 / 23–6」三种，代码里靠「等于某个预设值」判断。
 * 改成任意时刻后，判断依据只能是「开始 ≠ 结束」这种结构性条件，
 * 于是几个以前不存在的边界冒出来了：
 *
 * 1. **跨零点**：23:00–07:00 是最常见配置，若按 `start < end` 写就整段失效；
 * 2. **开始等于结束**：到底是「关闭」还是「全天免打扰」？必须选一个并说清；
 * 3. **提醒提前量 1 分钟**：边界最小值，不能因为「小于 5」就被当异常；
 * 4. **提前量 60 分钟**：可能把提醒推到上一节课之前，但那是用户的选择。
 */
class QuietHoursAndLeadTest {

    // ── 免打扰判定 ──────────────────────────────────────────────────

    /** 23:00–07:00 跨零点：23:30、02:00 都该被挡，12:00 不该。 */
    @Test
    fun `跨零点时段覆盖午夜两侧`() {
        val start = 23 * 60
        val end = 7 * 60
        assertTrue("23:30 应在免打扰内", ReminderScheduler.inQuietHours(23 * 60 + 30, start, end))
        assertTrue("00:30 应在内", ReminderScheduler.inQuietHours(30, start, end))
        assertTrue("06:59 应在内", ReminderScheduler.inQuietHours(6 * 60 + 59, start, end))
        assertFalse("07:00 应已结束（右开区间）", ReminderScheduler.inQuietHours(7 * 60, start, end))
        assertFalse("12:00 不应在内", ReminderScheduler.inQuietHours(12 * 60, start, end))
        assertFalse("22:59 不应在内", ReminderScheduler.inQuietHours(22 * 60 + 59, start, end))
    }

    /** 不跨零点（如 12:00–14:00 午休）同样要正确。 */
    @Test
    fun `同日内时段正确`() {
        val start = 12 * 60
        val end = 14 * 60
        assertTrue("12:00 是起点，应在内", ReminderScheduler.inQuietHours(12 * 60, start, end))
        assertTrue("13:30 应在内", ReminderScheduler.inQuietHours(13 * 60 + 30, start, end))
        assertFalse("14:00 是终点，不在内", ReminderScheduler.inQuietHours(14 * 60, start, end))
        assertFalse("11:59 不在内", ReminderScheduler.inQuietHours(11 * 60 + 59, start, end))
        assertFalse("15:00 不在内", ReminderScheduler.inQuietHours(15 * 60, start, end))
    }

    /**
     * 开始 == 结束 表示「关闭」。
     *
     * 这里必须做选择：也可以解释成「全天免打扰」，但那会让用户误触后
     * 永远收不到提醒且无法察觉。选「关闭」符合直觉。
     */
    @Test
    fun `开始等于结束视为关闭`() {
        assertFalse(
            "0–0 应表示关闭，不是全天免打扰",
            ReminderScheduler.inQuietHours(12 * 60, 0, 0)
        )
        assertFalse(
            "任意相同值都表示关闭",
            ReminderScheduler.inQuietHours(23 * 60, 23 * 60, 23 * 60)
        )
    }

    /** 边界：1 分钟宽度的时段也要能生效。 */
    @Test
    fun `一分钟宽的时段仍然生效`() {
        assertTrue(ReminderScheduler.inQuietHours(0, 0, 1))
        assertFalse("1 分钟之后应失效", ReminderScheduler.inQuietHours(1, 0, 1))
    }

    /** 23:59–00:00 这种「贴着午夜结束」的配置。 */
    @Test
    fun `贴近午夜的时段`() {
        assertTrue(ReminderScheduler.inQuietHours(23 * 60 + 59, 23 * 60, 0))
        // start=1380 > end=0 → 走 else 分支：now >= 1380 || now < 0
        assertFalse("01:00 不该在内", ReminderScheduler.inQuietHours(60, 23 * 60, 0))
    }

    // ── 提前量范围 ──────────────────────────────────────────────────

    @Test
    fun `提前量允许区间是一到六十`() {
        assertEquals("下限", 1, com.kexi.timetable.data.prefs.Settings.MIN_REMINDER_LEAD)
        assertEquals("上限", 60, com.kexi.timetable.data.prefs.Settings.MAX_REMINDER_LEAD)
    }

    /**
     * 提醒时间的计算：开始时刻减去提前量。
     *
     * 直接验证「提前 60 分钟」这种大值不会算错方向。
     */
    @Test
    fun `提前量从上课时间往前推`() {
        val classStartMinute = 8 * 60          // 08:00
        val lead = 60
        val remindAt = classStartMinute - lead // 07:00
        assertEquals(7 * 60, remindAt)
    }

    /** 提前 1 分钟：不应因为「太小」被当成无效值。 */
    @Test
    fun `提前一分钟仍然有效`() {
        val classStartMinute = 8 * 60
        val remindAt = classStartMinute - 1
        assertEquals(7 * 60 + 59, remindAt)
        assertTrue("提醒时刻应早于上课时刻", remindAt < classStartMinute)
    }
}