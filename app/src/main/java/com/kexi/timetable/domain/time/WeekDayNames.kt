package com.kexi.timetable.domain.time

/**
 * 星期名的唯一真源。
 *
 * 改造前这套字符串在 8 个文件里各写了一遍：
 * - `"一二三四五六日"`：ConflictChecker、ImportConflicts、CourseDetail、CourseBlock
 * - `listOf("周一"…"周日")`：RootScreen、ScheduleImageExport
 *
 * 这不是美学问题：`CourseDetail.kt:80` 用的是 `"一二三四五六日"[s.dayOfWeek - 1]`，
 * 没有越界保护 —— 若 `dayOfWeek` 越界（导入脏数据 / 将来放宽取值范围）会直接
 * `StringIndexOutOfBoundsException` 崩溃；而 `ConflictChecker.kt:36` 同类代码用的是
 * `getOrNull(...) ?: "?"`。同一个语义、两种健壮性，靠人记住「哪处安全」不可持续。
 *
 * 这里把两种形态都收进来，并提供**带越界兜底**的访问函数。
 */
object WeekDayNames {

    /** 单字：一 二 三 四 五 六 日。索引 = dayOfWeek - 1。 */
    const val SINGLE = "一二三四五六日"

    /** 双字全称：周一 … 周日。索引 = dayOfWeek - 1。 */
    val FULL: List<String> = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    /** 越界兜底文案。宁可显示 `?`，也不让一个脏数据把整个界面打崩。 */
    const val UNKNOWN = "?"

    /**
     * 取单字星期名。
     * @param dayOfWeek 1（周一）… 7（周日）。越界返回 [UNKNOWN]。
     */
    fun single(dayOfWeek: Int): String =
        SINGLE.getOrNull(dayOfWeek - 1)?.toString() ?: UNKNOWN

    /**
     * 取双字星期名（周一…周日）。
     * @param dayOfWeek 1（周一）… 7（周日）。越界返回 [UNKNOWN]。
     */
    fun full(dayOfWeek: Int): String =
        FULL.getOrNull(dayOfWeek - 1) ?: UNKNOWN
}