package com.kexi.timetable.domain.model

import com.kexi.timetable.domain.time.WeekMask

/** 渲染用的"一次发生"：课程 × 某一天 × 某几节。 */
data class Occurrence(
    val courseId: Long,
    val courseTimeId: Long,
    val name: String,
    val teacher: String,
    val room: String,
    val category: Int,
    val colorArgb: Int,
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val startMinute: Int,
    val endMinute: Int,
    val mask: WeekMask,
    val starred: Boolean = false,
    val isOverride: Boolean = false
) {
    val sectionSpan: Int get() = endSection - startSection + 1
}