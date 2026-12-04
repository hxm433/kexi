package com.kexi.timetable.domain.model

/** 学期：开学日 + 总周数，周次一律由 WeekMath 从 startEpochDay 推。 */
data class Semester(
    val id: Long = 0,
    val name: String,
    val startEpochDay: Long,
    val totalWeeks: Int = 20,
    val archived: Boolean = false
)