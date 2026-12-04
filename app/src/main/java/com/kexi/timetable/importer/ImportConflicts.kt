package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.schedule.OverlapRules
import com.kexi.timetable.domain.schedule.WeekSpan
import com.kexi.timetable.domain.time.WeekDayNames

/**
 * 导入落库前的一处时间冲突。
 *
 * 和 [com.kexi.timetable.domain.schedule.SlotConflict] 的区别：这里两边都是「课程名 + 时段」，
 * 需要把**导入的课程**和**撞上的课程**都写清楚 —— 用户在校对页要能一眼找到该取消勾选哪一条。
 */
data class ImportConflict(
    val incoming: String,
    val other: String,
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val otherStart: Int,
    val otherEnd: Int,
    /** 冲突草稿在 `ParsedSchedule.drafts` 里的下标；-1 表示调用方没提供。 */
    val incomingIndex: Int = -1,
    /** 草稿彼此冲突时另一条的下标；与库内课程冲突时为 -1。 */
    val otherIndex: Int = -1
) {
    fun message(): String = buildString {
        append("✗ 「")
        append(incoming)
        append("」周")
        append(dayName(dayOfWeek))
        append(" 第 ")
        append(range(startSection, endSection))
        append(" 节 与「")
        append(other)
        append("」（周")
        append(dayName(dayOfWeek))
        append(" 第 ")
        append(range(otherStart, otherEnd))
        append(" 节）时间冲突")
    }

    /** 校对页每条草稿下面的一行提示，比 [message] 短。 */
    fun shortMessage(): String = buildString {
        append("与")
        if (otherIndex >= 0) append("本批")
        append("「")
        append(other)
        append("」周")
        append(dayName(dayOfWeek))
        append(" 第 ")
        append(range(otherStart, otherEnd))
        append(" 节冲突")
    }

    private fun range(a: Int, b: Int) = if (a == b) "$a" else "$a-$b"

    private fun dayName(day: Int) = WeekDayNames.single(day)
}

/**
 * 找出这批待导入草稿的全部时间冲突。
 *
 * 两类都要查：
 *  1. **与库内已有课程**冲突 —— 以前完全没查，于是「先导一份、再导一份」会把两门课
 *     叠进同一格（用户看到的「同一时间段两种课程叠加」）；
 *  2. 勾选的草稿**彼此之间**冲突 —— 校对页会把冲突草稿标红并取消勾选，但用户可以手动再勾上。
 *
 * 判定复用 [OverlapRules]，和周视图拖动、课程保存同一套规则（同天 + 节次相交 + 周次有交集）。
 */
fun findImportConflicts(
    existing: List<CourseWithSlots>,
    drafts: List<CourseDraft>
): List<ImportConflict> {
    val out = ArrayList<ImportConflict>()

    val draftSpans = drafts.map { it.asSpan() }

    for ((draftIndex, d) in drafts.withIndex()) {
        // 1) 库里已有的课
        for (c in existing) {
            val hit = c.slots.firstOrNull { s ->
                OverlapRules.overlaps(draftSpans[draftIndex], s.asSpan())
            } ?: continue
            out += ImportConflict(
                incoming = d.name,
                other = c.course.name,
                dayOfWeek = d.dayOfWeek,
                startSection = d.startSection,
                endSection = d.endSection,
                otherStart = hit.startSection,
                otherEnd = hit.endSection,
                incomingIndex = draftIndex
            )
        }
    }

    // 2) 草稿彼此之间：按输入下标升序消费，冲突提示顺序与逐对扫描时一致
    for ((i, j) in OverlapRules.draftPairs(draftSpans).sortedWith(compareBy({ it.first }, { it.second }))) {
        val a = drafts[i]
        val b = drafts[j]
        out += ImportConflict(
            incoming = a.name,
            other = b.name,
            dayOfWeek = a.dayOfWeek,
            startSection = a.startSection,
            endSection = a.endSection,
            otherStart = b.startSection,
            otherEnd = b.endSection,
            incomingIndex = i,
            otherIndex = j
        )
    }
    return out
}

private fun CourseDraft.asSpan(): WeekSpan =
    WeekSpan(dayOfWeek, startSection, endSection, mask)

private fun CourseSlot.asSpan(): WeekSpan =
    WeekSpan(dayOfWeek, startSection, endSection, mask)
