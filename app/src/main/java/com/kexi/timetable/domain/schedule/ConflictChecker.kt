package com.kexi.timetable.domain.schedule

import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.time.WeekMask
import com.kexi.timetable.domain.time.WeekDayNames

/**
 * 一处冲突：撞上了哪门课、撞在哪天哪几节。
 *
 * 提示必须**可定位**：只写「第 3 节冲突」用户还得自己去数格子，所以把星期、
 * 自己占的节次范围、对方占的节次范围都带上。
 */
data class SlotConflict(
    val courseName: String,
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val otherStart: Int,
    val otherEnd: Int
) {
    fun message(): String = buildString {
        append("✗ 周")
        append(dayName(dayOfWeek))
        append(" 第 ")
        append(if (startSection == endSection) "$startSection" else "$startSection-$endSection")
        append(" 节 与「")
        append(courseName)
        append("」（周")
        append(dayName(dayOfWeek))
        append(" 第 ")
        append(if (otherStart == otherEnd) "$otherStart" else "$otherStart-$otherEnd")
        append(" 节）时间冲突，同一时段只能安排一门课")
    }
}

private fun dayName(day: Int): String =
    WeekDayNames.single(day)

/**
 * 「同一时段只能有一门课」的唯一判定。
 *
 * 原来在保存课程和拖动调课里各写了一遍，两边的忽略规则还不一样
 * （保存时忽略整门课，拖动时只忽略被移动的那几段），容易改一处漏一处。
 */
object ConflictChecker {

    /**
     * @param courses 现有全部课程（含自己）
     * @param moving 待写入的时段
     * @param skipCourseId 要忽略的课程 id（编辑自己时传自己的 id）
     * @param skipSlotIds 只忽略这些时段；为空表示整门 [skipCourseId] 都忽略
     */
    fun find(
        courses: List<CourseWithSlots>,
        moving: List<CourseSlot>,
        skipCourseId: Long = 0L,
        skipSlotIds: Set<Long> = emptySet()
    ): SlotConflict? {
        if (moving.isEmpty()) return null
        for (slot in moving) {
            for (c in courses) {
                for (other in c.slots) {
                    if (c.course.id == skipCourseId && (skipSlotIds.isEmpty() || other.id in skipSlotIds)) continue
                    if (!overlaps(slot, other)) continue
                    return SlotConflict(
                        courseName = c.course.name,
                        dayOfWeek = slot.dayOfWeek,
                        startSection = slot.startSection,
                        endSection = slot.endSection,
                        otherStart = other.startSection,
                        otherEnd = other.endSection
                    )
                }
            }
        }
        return null
    }

    /**
     * 找最近的可用时段：整门课往后挪多少节 / 挪几天能避开所有冲突。
     *
     * 搜索顺序是「先往后挪节次、再往后挪星期」—— 学生调课最自然的动作是「这节课往后挪一节」，
     * 而不是「换到周四」。返回 null 表示整周都排不下。
     */
    fun findFreeShift(
        courses: List<CourseWithSlots>,
        slots: List<CourseSlot>,
        maxSection: Int,
        skipCourseId: Long = 0L
    ): Pair<Int, Int>? {
        if (slots.isEmpty()) return null
        // 外层是「天」、内层是「节」：同一节次往后挪一格，比换到另一天更贴近学生习惯。
        // （之前两层写反了，实测会直接把课挪到第二天。）
        for (dayDelta in 0..6) {
            for (secDelta in 0..maxSection) {
                val moved = slots.map {
                    it.copy(
                        dayOfWeek = it.dayOfWeek + dayDelta,
                        startSection = it.startSection + secDelta,
                        endSection = it.endSection + secDelta
                    )
                }
                val outOfRange = moved.any {
                    it.dayOfWeek !in 1..7 || it.startSection < 1 || it.endSection > maxSection
                }
                if (outOfRange) continue
                if (find(courses, moved, skipCourseId) == null) return dayDelta to secDelta
            }
        }
        return null
    }

    /**
     * 目标格（[day] 的 [start]..[end] 节）上，被**其他课程**占掉的周次集合。
     *
     * 移动 / 拉伸时用它做「按周拆分」：只挪不冲突的那些周，冲突的周留在原位。
     * 这就是「偶数周冲突就只改奇数周」的实现基础。
     */
    fun blockedWeeks(
        courses: List<CourseWithSlots>,
        day: Int,
        start: Int,
        end: Int,
        excludeCourseId: Long
    ): WeekMask {
        var bits = 0L
        for (c in courses) {
            if (c.course.id == excludeCourseId) continue
            for (s in c.slots) {
                if (s.dayOfWeek != day) continue
                if (s.startSection > end || s.endSection < start) continue
                bits = bits or s.mask.bits
            }
        }
        return WeekMask(bits)
    }

    /** 同一天 + 节次相交 + 周次有交集。 */
    fun overlaps(a: CourseSlot, b: CourseSlot): Boolean =
        a.dayOfWeek == b.dayOfWeek &&
            a.startSection <= b.endSection && b.startSection <= a.endSection &&
            (a.mask.bits and b.mask.bits) != 0L
}
