package com.kexi.timetable.domain.model

/** 日程条目：和课程同屏显示，但不占课表格子。 */
data class CalendarEvent(
    val id: Long = 0,
    val timetableId: Long,
    val title: String,
    val location: String = "",
    val note: String = "",
    val dateEpochDay: Long,
    val startMinute: Int,
    val endMinute: Int,
    val allDay: Boolean = false,
    val done: Boolean = false
)