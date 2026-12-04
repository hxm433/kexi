package com.kexi.timetable.data.repo

import com.kexi.timetable.data.db.entity.CourseEntity
import com.kexi.timetable.data.db.entity.CourseTimeEntity
import com.kexi.timetable.data.db.entity.DayExceptionEntity
import com.kexi.timetable.data.db.entity.SectionSchemeEntity
import com.kexi.timetable.data.db.entity.SectionSlotEntity
import com.kexi.timetable.data.db.entity.SemesterEntity
import com.kexi.timetable.data.db.entity.TimetableEntity
import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.SectionSlot
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.model.Timetable
import com.kexi.timetable.domain.time.WeekMask
import java.time.LocalDate

// 拆分后多个类共用同一套实体/领域映射，因此改成 internal 顶层函数，
// 保持原有转换逻辑一字不改（此前是本文件 private）。
internal const val REPO_TAG = "KexiRepository"

/** 按当前日期给出学期名：1–7 月春季，8–12 月秋季。避免写死年份过期。 */
internal fun computeSemesterName(date: LocalDate = LocalDate.now()): String =
    "${date.year} ${if (date.monthValue <= 7) "春" else "秋"}"

internal fun SemesterEntity.toDomain() = Semester(id, name, startEpochDay, totalWeeks, archived)
internal fun Semester.toEntity() = SemesterEntity(id, name, startEpochDay, totalWeeks, archived)

internal fun TimetableEntity.toDomain() = Timetable(id, semesterId, name, sortOrder, schemeId, colorSeed)

internal fun SectionSchemeEntity.toDomain(slots: List<SectionSlot>) = SectionScheme(
    id, name, uniform, firstStartMinute, sectionMinutes, breakMinutes, slotCount, slots
)

internal fun SectionScheme.toEntity() = SectionSchemeEntity(
    id, name, uniform, firstStartMinute, sectionMinutes, breakMinutes, slotCount
)

internal fun SectionSlot.toEntity(schemeId: Long) = SectionSlotEntity(
    schemeId = schemeId, idx = idx, startMinute = startMinute, endMinute = endMinute,
    kind = kind, label = label
)

internal fun SectionSlotEntity.toDomain() = SectionSlot(idx, startMinute, endMinute, kind, label)

internal fun CourseEntity.toDomain() = Course(
    id, timetableId, name, teacher, room, note, category, colorArgb, credit, starred, reminderLead
)

internal fun Course.toEntity() = CourseEntity(
    id, timetableId, name, teacher, room, note, category, colorArgb, credit, starred, reminderLead
)

internal fun CourseTimeEntity.toDomain() = CourseSlot(
    id, courseId, dayOfWeek, startSection, endSection, WeekMask(weeksMask), roomOverride, teacherOverride
)

internal fun CourseSlot.toEntity(courseId: Long) = CourseTimeEntity(
    id = 0, courseId = courseId, dayOfWeek = dayOfWeek, startSection = startSection,
    endSection = endSection, weeksMask = mask.bits, roomOverride = roomOverride,
    teacherOverride = teacherOverride
)

internal fun DayExceptionEntity.toDomain() = DayException(
    id, timetableId, dateEpochDay, kind, courseId, courseTimeId,
    targetEpochDay, targetStartSection, targetEndSection, note
)

internal fun DayException.toEntity() = DayExceptionEntity(
    id, timetableId, dateEpochDay, kind, courseId, courseTimeId,
    targetEpochDay, targetStartSection, targetEndSection, note
)