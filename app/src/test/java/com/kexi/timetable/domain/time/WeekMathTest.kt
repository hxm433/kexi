package com.kexi.timetable.domain.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 周次计算是课表的地基：开学周、跨年、开学前这些边界错一个，
 * 整个学期的"第几周"就全错位。之前这一块没有任何测试，上线前补上。
 */
class WeekMathTest {

    // 开学日是周一
    private val startMon = LocalDate.of(2026, 9, 7).toEpochDay()

    @Test
    fun `开学日即第 1 周`() {
        assertEquals(1, WeekMath.weekOf(LocalDate.of(2026, 9, 7), startMon))
        assertEquals(1, WeekMath.weekOf(LocalDate.of(2026, 9, 13), startMon)) // 周日仍是第 1 周
    }

    @Test
    fun `开学日在周三 第 1 周从当周一开始`() {
        val start = LocalDate.of(2026, 9, 9).toEpochDay() // 周三
        // 周一 9/7 就属于第 1 周
        assertEquals(1, WeekMath.weekOf(LocalDate.of(2026, 9, 7), start))
        assertEquals(1, WeekMath.weekOf(LocalDate.of(2026, 9, 9), start))
        assertEquals(2, WeekMath.weekOf(LocalDate.of(2026, 9, 14), start))
    }

    @Test
    fun `跨年学期 周次连续不断`() {
        // 2025-12-29 是周一，开学；2026-01-05 应属第 2 周
        val start = LocalDate.of(2025, 12, 29).toEpochDay()
        assertEquals(1, WeekMath.weekOf(LocalDate.of(2025, 12, 29), start))
        assertEquals(2, WeekMath.weekOf(LocalDate.of(2026, 1, 5), start))
        assertEquals(3, WeekMath.weekOf(LocalDate.of(2026, 1, 12), start))
    }

    @Test
    fun `开学前返回非正数 不误判成第 1 周`() {
        val before = WeekMath.weekOf(LocalDate.of(2026, 9, 6), startMon) // 开学前一天（周日）
        assertTrue("开学前应为 0 或负数，实际 $before", before <= 0)
    }

    @Test
    fun `dateOf 与 weekOf 往返一致`() {
        for (week in 1..20) {
            val mon = WeekMath.dateOf(week, 1, startMon)
            assertEquals("第 $week 周的周一应算回第 $week 周", week, WeekMath.weekOf(mon, startMon))
        }
    }

    @Test
    fun `formatMinute 跨零点与负值都能归一`() {
        assertEquals("08:05", WeekMath.formatMinute(8 * 60 + 5))
        assertEquals("00:00", WeekMath.formatMinute(24 * 60)) // 24:00 → 00:00
        assertEquals("23:55", WeekMath.formatMinute(-5))      // 负值回绕
    }
}
