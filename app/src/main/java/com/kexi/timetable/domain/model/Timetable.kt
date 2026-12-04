package com.kexi.timetable.domain.model

/** 课表：一个学期下可以挂多张（主课表 / 副课表 / 蹭课表）。 */
data class Timetable(
    val id: Long = 0,
    val semesterId: Long,
    val name: String,
    val sortOrder: Int = 0,
    val schemeId: Long? = null,
    val colorSeed: Int = 0
)