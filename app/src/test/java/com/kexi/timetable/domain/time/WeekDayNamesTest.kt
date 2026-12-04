package com.kexi.timetable.domain.time

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 星期名单一真源的守卫。
 *
 * 收口前这套字符串散在 8 个文件里，且健壮性不一致：
 * - `ConflictChecker` / `ImportConflicts` / `CourseBlock` 用 `getOrNull(...) ?: "?"`
 * - `CourseDetail` 用 `"一二三四五六日"[s.dayOfWeek - 1]` —— **无越界保护**
 * - `RootScreen` / `ScheduleImageExport` 各有一份 `listOf("周一"…)` 拷贝
 *
 * 同一个语义两套健壮性，靠人记住「哪处安全」不可持续。收口到 [WeekDayNames] 后，
 * 本测试锁死三件事：值正确、越界不崩、两种形态一致。
 */
class WeekDayNamesTest {

    @Test
    fun `单字与双字在 1 到 7 上都正确`() {
        val single = listOf("一", "二", "三", "四", "五", "六", "日")
        val full = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
        for (d in 1..7) {
            assertEquals("single($d)", single[d - 1], WeekDayNames.single(d))
            assertEquals("full($d)", full[d - 1], WeekDayNames.full(d))
        }
    }

    /**
     * 越界必须返回兜底值，**不能抛异常**。
     *
     * 这条直接对应改造前的崩溃风险：`CourseDetail.kt` 用字符串下标取值，
     * 一个 dayOfWeek=0 或 8 的脏数据就会让课程详情页崩掉。
     */
    @Test
    fun `越界返回兜底值而不抛异常`() {
        for (bad in listOf(0, -1, 8, 99, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertEquals("single($bad) 应兜底", WeekDayNames.UNKNOWN, WeekDayNames.single(bad))
            assertEquals("full($bad) 应兜底", WeekDayNames.UNKNOWN, WeekDayNames.full(bad))
        }
    }

    @Test
    fun `两种形态长度一致且无空值`() {
        assertEquals(7, WeekDayNames.SINGLE.length)
        assertEquals(7, WeekDayNames.FULL.size)
        assertEquals("FULL 不应含空串", false, WeekDayNames.FULL.any { it.isBlank() })
    }
}