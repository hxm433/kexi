package com.kexi.timetable.domain.schedule

import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.Occurrence
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.time.WeekMath
import java.time.LocalDate

/** 课程 + 它的全部时段，渲染与冲突检测的最小输入。 */
data class CourseWithSlots(
    val course: Course,
    val slots: List<CourseSlot>
)

/**
 * 把「课程表数据 + 某一天」折叠成当天的发生列表。
 *
 * 顺序很重要：先按周掩码铺开 → 再套当天例外（停整天 > 停单课 > 调出 > 补入），
 * 最后按开始时间排序。调课的"补入"在目标日侧生效，所以同一条例外会在两个日期各读一次。
 */
object OccurrenceBuilder {

    fun buildForDate(
        date: LocalDate,
        semester: Semester,
        courses: List<CourseWithSlots>,
        exceptions: List<DayException>,
        scheme: SectionScheme
    ): List<Occurrence> {
        val week = WeekMath.weekOf(date, semester.startEpochDay)
        val epochDay = date.toEpochDay()
        val todayExceptions = exceptions.filter { it.dateEpochDay == epochDay }

        // 停整天：直接空
        if (todayExceptions.any { it.kind == DayException.KIND_CANCEL_DAY }) return emptyList()

        // 假期不铺课（补课例外仍然生效，所以放到后面处理）
        val base = ArrayList<Occurrence>()
        if (week in 1..semester.totalWeeks) {
            for (c in courses) {
                for (s in c.slots) {
                    if (s.dayOfWeek != date.dayOfWeek.value) continue
                    if (week !in s.mask) continue
                    base += toOccurrence(c.course, s, scheme, isOverride = false)
                }
            }
        }

        // 停单课 / 调出（原日）
        //
        // 注意：**courseTimeId 和 courseId 是两张表的 id，会撞号**（都从 1 开始）。
        // 之前把两者塞进同一个 Set 再同时比对，停「课程 5」会把「时段 id 恰好是 5」
        // 的另一门课一起删掉 —— 表现是「停了一门课，另一门也消失了」。
        // 现在按「有 courseTimeId 就只删这一段，没有才删整门课」分开处理。
        val scoped = todayExceptions.filter {
            it.kind == DayException.KIND_CANCEL_COURSE || it.kind == DayException.KIND_MOVE
        }
        val removedSlotIds = scoped.mapNotNull { it.courseTimeId }.toSet()
        val removedWholeCourseIds = scoped
            .filter { it.courseTimeId == null }
            .mapNotNull { it.courseId }
            .toSet()
        val kept = base.filterNot {
            it.courseTimeId in removedSlotIds || it.courseId in removedWholeCourseIds
        }

        // 补入 / 调入（目标日）
        val added = ArrayList<Occurrence>()
        for (ex in exceptions) {
            val landsToday = when (ex.kind) {
                DayException.KIND_ADD -> ex.targetEpochDay == epochDay || ex.dateEpochDay == epochDay
                DayException.KIND_MOVE -> ex.targetEpochDay == epochDay
                else -> false
            }
            if (!landsToday) continue
            val owner = courses.firstOrNull { it.course.id == ex.courseId } ?: continue
            val origin = owner.slots.firstOrNull { it.id == ex.courseTimeId }
            val startSec = ex.targetStartSection ?: origin?.startSection ?: continue
            val endSec = ex.targetEndSection ?: origin?.endSection ?: startSec
            added += toOccurrence(
                owner.course,
                CourseSlot(
                    id = origin?.id ?: 0,
                    courseId = owner.course.id,
                    dayOfWeek = date.dayOfWeek.value,
                    startSection = startSec,
                    endSection = endSec,
                    mask = origin?.mask ?: com.kexi.timetable.domain.time.WeekMask.NONE,
                    roomOverride = origin?.roomOverride,
                    teacherOverride = origin?.teacherOverride
                ),
                scheme,
                isOverride = true
            )
        }

        return (kept + added).sortedWith(compareBy({ it.startMinute }, { it.endMinute }))
    }

    private fun toOccurrence(
        course: Course,
        slot: CourseSlot,
        scheme: SectionScheme,
        isOverride: Boolean
    ): Occurrence = Occurrence(
        courseId = course.id,
        courseTimeId = slot.id,
        name = course.name,
        teacher = slot.teacherOverride ?: course.teacher,
        room = slot.roomOverride ?: course.room,
        category = course.category,
        colorArgb = course.colorArgb,
        dayOfWeek = slot.dayOfWeek,
        startSection = slot.startSection,
        endSection = slot.endSection,
        startMinute = scheme.startMinuteOf(slot.startSection),
        endMinute = scheme.endMinuteOf(slot.endSection),
        mask = slot.mask,
        starred = course.starred,
        isOverride = isOverride
    )
}
