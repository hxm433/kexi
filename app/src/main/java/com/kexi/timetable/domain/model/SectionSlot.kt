package com.kexi.timetable.domain.model

/** 节次方案里的一行：kind=0 是课节，kind=1 是自定义时段（午休、晚自习）。 */
data class SectionSlot(
    val idx: Int,
    val startMinute: Int,
    val endMinute: Int,
    val kind: Int = KIND_SECTION,
    val label: String = ""
) {
    companion object {
        const val KIND_SECTION = 0
        const val KIND_BREAK = 1
    }
}