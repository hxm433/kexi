package com.kexi.timetable.importer.stitch

import com.kexi.timetable.importer.Confidence
import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.DraftWarning
import com.kexi.timetable.importer.ImportRepository
import com.kexi.timetable.importer.ParsedSchedule

/**
 * 多张截图各自解析后的结构化合并。
 *
 * 图像层拼接不可行（宽度不一致、内存超限、内容完全对不上）时走这里：
 * 每张图独立识别一次，再按「课名 + 星期 + 起始节次」把同一时段收敛成一条。
 *
 * 三条规则，缺一条就会出错：
 * 1. 键相同、周次相同 → 同一门课的同一时段被识别了两遍，留一条；
 * 2. 键相同、周次不同 → **合法的「同门课不同周次」**（单周 / 双周、1-8 周 / 9-16 周），
 *    必须并集而不是当成冲突 —— 合并成一条或丢掉一条都会让课表少几周；
 * 3. 键相同、教室或教师不同 → 两张图的来源不一致。保留先出现的非空值，
 *    把差异写进 issues 并降级成 YELLOW，交给校对页人工确认 —— **绝不静默丢弃**。
 */
object DraftMerger {

    /** 去重键：课名（去空白）+ 星期 + 起始节次。结束节次不进键：同一起点就是同一时段。 */
    private data class Key(val name: String, val day: Int, val start: Int)

    fun merge(schedules: List<ParsedSchedule>): ParsedSchedule {
        if (schedules.isEmpty()) {
            return ParsedSchedule(source = ImportRepository.SOURCE_OCR_IMG)
        }

        val grouped = LinkedHashMap<Key, MutableList<CourseDraft>>()
        for (s in schedules) {
            for (d in s.drafts) {
                grouped.getOrPut(Key(d.name.trim(), d.dayOfWeek, d.startSection)) { ArrayList() } += d
            }
        }

        val merged = ArrayList<CourseDraft>(grouped.size)
        for (group in grouped.values) {
            val first = group.first()
            val weeks = LinkedHashSet<Int>()
            val issues = ArrayList<String>()
            for (d in group) {
                weeks += d.weeks
                for (issue in d.issues) if (issue !in issues) issues += issue
            }

            fun distinctValues(select: (CourseDraft) -> String): List<String> =
                group.map { select(it).trim() }.filter { it.isNotEmpty() }.distinct()

            val teachers = distinctValues { it.teacher }
            val rooms = distinctValues { it.room }

            if (rooms.size > 1) issues += "多来源差异：教室 ${rooms.joinToString(" / ")}"
            if (teachers.size > 1) issues += "多来源差异：教师 ${teachers.joinToString(" / ")}"

            // 有来源差异就必须人工看；没有差异时取最差的那条置信度 ——
            // 某一张图读得不确定，合并后不能因为另一张读得干净就把它洗白。
            val confidence = if (rooms.size > 1 || teachers.size > 1) Confidence.YELLOW
            else group.maxByOrNull { it.confidence.ordinal }?.confidence ?: Confidence.GREEN

            merged += CourseDraft(
                name = first.name.trim(),
                teacher = teachers.firstOrNull().orEmpty(),
                room = rooms.firstOrNull().orEmpty(),
                dayOfWeek = first.dayOfWeek,
                startSection = first.startSection,
                endSection = first.endSection,
                weeks = weeks.sorted(),
                confidence = confidence,
                issues = issues
            )
        }

        // 多条警告必须能追溯到是哪张图报的，否则「第 3 行有疑点」在校对页无从核对。
        val multi = schedules.size > 1
        val warnings = ArrayList<DraftWarning>()
        schedules.forEachIndexed { index, s ->
            for (w in s.warnings) {
                warnings += if (multi) DraftWarning(w.index, "第 ${index + 1} 张：${w.message}") else w
            }
        }

        return ParsedSchedule(
            drafts = merged,
            warnings = warnings,
            source = ImportRepository.SOURCE_OCR_IMG
        ).withDefaultSelection()
    }
}