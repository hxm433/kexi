package com.kexi.timetable.data.io

import com.kexi.timetable.domain.model.CalendarEvent
import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.model.Timetable

/**
 * 一份解析好的备份。
 *
 * 恢复是**覆盖式**的：先清空当前库，再按这里的顺序重建 ——
 * 所以调用方必须先让用户确认。
 */
data class BackupPayload(
    val semesters: List<Semester>,
    val timetables: List<Timetable>,
    val schemes: List<SectionScheme>,
    val courses: List<BackupCourse>,
    val exceptions: List<DayException>,
    val events: List<BackupEvent> = emptyList()
) {
    val courseCount: Int get() = courses.size
    val isEmpty: Boolean
        get() = semesters.isEmpty() && courses.isEmpty() && events.isEmpty()
}

/** 一门课 + 它所属的旧课表 id + 它的时段。 */
data class BackupCourse(
    val tableId: Long,
    val course: Course,
    val slots: List<CourseSlot>
)

/** 一条日程 + 它所属的旧课表 id（日程挂课表，恢复时要换 id）。 */
data class BackupEvent(
    val tableId: Long,
    val event: CalendarEvent
)

data class RestoreResult(
    val semesters: Int,
    val timetables: Int,
    val courses: Int,
    val slots: Int,
    val events: Int = 0,
    /**
     * 恢复时**被丢弃**的重叠时段数。
     *
     * 旧版备份里可能带重叠时段（那时代码没护栏），恢复时不硬拒、而是丢掉后来的那个，
     * 用户至少能拿回其余数据。这个数字要报给用户，否则会「悄悄少了几个时段」。
     */
    val droppedSlots: Int = 0
) {
    fun message(): String = buildString {
        append("✓ 已恢复 $semesters 个学期 / $timetables 张课表 / $courses 门课（$slots 个时段")
        if (events > 0) append(" / $events 条日程")
        append("）")
        // 丢弃数必须显式说出来：重叠时段是**同一时间两节课**，属于必须清理的脏数据。
        // 不说的话用户只会发现「课少了几个时段」却不知道原因。
        if (droppedSlots > 0) {
            append("\n⚠ 有 $droppedSlots 个时段与已有课程时间重叠，已丢弃")
        }
    }
}
