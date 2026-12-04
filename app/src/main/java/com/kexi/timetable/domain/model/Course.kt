package com.kexi.timetable.domain.model

import com.kexi.timetable.domain.time.WeekMask

/** 课程类型：决定用哪一组 M3 容器色（不给每种课高饱和色）。 */
object Category {
    const val REQUIRED = 0   // 必修 / 专业课 → primaryContainer
    const val ELECTIVE = 1   // 通识 / 选修 → secondaryContainer
    const val LAB = 2        // 实践 / 实验 → tertiaryContainer
    const val OTHER = 3      // 自习 / 考试 / 其他 → Sage

    fun label(c: Int): String = when (c) {
        REQUIRED -> "必修"
        ELECTIVE -> "选修"
        LAB -> "实验"
        else -> "其他"
    }
}

data class Course(
    val id: Long = 0,
    val timetableId: Long,
    val name: String,
    val teacher: String = "",
    val room: String = "",
    val note: String = "",
    val category: Int = Category.REQUIRED,
    val colorArgb: Int = 0,
    val credit: Float = 0f,
    val starred: Boolean = false,
    /** null = 跟随全局提醒提前量 */
    val reminderLead: Int? = null
)

/** 课程的一个时段：星期 + 节次区间 + 周次掩码，可带教师/教室覆盖。 */
data class CourseSlot(
    val id: Long = 0,
    val courseId: Long = 0,
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val mask: WeekMask,
    val roomOverride: String? = null,
    val teacherOverride: String? = null
)