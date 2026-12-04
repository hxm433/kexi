package com.kexi.timetable.domain.time

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * 周次计算。
 *
 * 两家旧实现的坑：
 *  - WakeUp：`days - (dowToday - dowStart)`，没设 termStartDate 时周界会跟着开学日的星期几漂移；
 *  - 下一节：`days / 7 + 1`，完全不对齐，默认开学日是周二，于是要 `week_offset` 手动补救。
 *
 * 这里统一：**存储保留用户填的开学日，计算时先回退到当周周一**。
 * 于是"开学日填周三"→ 第 1 周从当周一开始，周三仍属第 1 周，语义正确且无需偏移项。
 */
object WeekMath {

    fun weekOneMonday(startEpochDay: Long): LocalDate =
        LocalDate.ofEpochDay(startEpochDay)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** 1-based 周次；开学前返回 0 或负数。 */
    fun weekOf(date: LocalDate, startEpochDay: Long): Int {
        // 必须向下取整：开学前 5 天若用整除会算成 0，再 +1 就错判成第 1 周
        val days = ChronoUnit.DAYS.between(weekOneMonday(startEpochDay), date)
        return Math.floorDiv(days, 7L).toInt() + 1
    }

    fun dateOf(week: Int, dayOfWeek: Int, startEpochDay: Long): LocalDate =
        weekOneMonday(startEpochDay).plusDays(((week - 1) * 7 + (dayOfWeek - 1)).toLong())

    fun mondayOf(date: LocalDate): LocalDate =
        date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun isInTerm(week: Int, totalWeeks: Int): Boolean = week in 1..totalWeeks

    fun formatMinute(minute: Int): String {
        val m = ((minute % 1440) + 1440) % 1440
        return "%02d:%02d".format(m / 60, m % 60)
    }

    fun nowMinute(): Int {
        val now = LocalTime.now()
        return now.hour * 60 + now.minute
    }
}
