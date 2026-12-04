package com.kexi.timetable.domain.model

/** 例外日：某一天对课表的局部改写。 */
data class DayException(
    val id: Long = 0,
    val timetableId: Long,
    val dateEpochDay: Long,
    val kind: Int,
    val courseId: Long? = null,
    val courseTimeId: Long? = null,
    val targetEpochDay: Long? = null,
    val targetStartSection: Int? = null,
    val targetEndSection: Int? = null,
    val note: String = ""
) {
    companion object {
        const val KIND_CANCEL_DAY = 0    // 停整天
        const val KIND_CANCEL_COURSE = 1 // 停单课
        const val KIND_MOVE = 2          // 调课：原日 → 目标日
        const val KIND_ADD = 3           // 补课：在目标日插一节
    }
}