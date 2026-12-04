package com.kexi.timetable.importer.parser

import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.dayIndexOf
import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.DraftWarning
import com.kexi.timetable.importer.FieldScore
import com.kexi.timetable.importer.FieldSource
import com.kexi.timetable.importer.ParsedSchedule
import com.kexi.timetable.importer.parseWeeks
import com.kexi.timetable.importer.rule.RulePack

/**
 * 通用 CSV：英文表头。
 *
 * 必需列 `name, day, start, end, weeks`，可选 `teacher, room`：
 *
 * ```csv
 * name,teacher,room,day,start,end,weeks
 * 高等数学,周明,逸夫楼201,1,1,2,1-16
 * ```
 *
 * 周次列支持 `~` 区间。
 *
 * 重写说明（P2-b）：列定位收成 [Columns]，「行 → 草稿」收成 [readRow]，
 * 「跳过」用 [RowResult.Skipped] 显式表达（`reason == null` 表示静默跳过）。
 *
 * **行为细节原样保留**（改前就是这些语义，别当成 bug 修）：
 * - 命中条件是表头**五个列名全含**，少一个就不是这个解析器；
 * - `end` 列缺失或不可解析 → 退化成 `start`，再 `coerceAtLeast(start)`；
 * - `weeks` 列不可解析 → **不记警告**，直接按全部周（中文表头那支才记警告）。
 */
class CsvParser(
    private val totalWeeks: Int = 25,
    private val pack: RulePack = RulePack.GENERAL
) : TextParser {

    override fun canParse(content: String): Boolean {
        val lines = content.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.size < 2) return false
        val head = lines.first().lowercase()
        return REQUIRED_COLUMNS.all { head.contains(it) }
    }

    override fun parse(content: String): ParsedSchedule {
        // 分隔符只嗅探**第一行**（第一行是空行时就按默认逗号）
        val firstLine = content.lineSequence().firstOrNull()
        val delimiter = when {
            firstLine?.contains('\t') == true -> '\t'
            firstLine?.contains(';') == true -> ';'
            else -> ','
        }

        val rows = splitCsvRows(content, delimiter)
        if (rows.size < 2) return ParsedSchedule()

        val columns = Columns(rows.first().map { it.trim().lowercase() })
        val cName = columns["name"] ?: return ParsedSchedule()
        val cDay = columns["day"] ?: return ParsedSchedule()
        val cStart = columns["start"] ?: return ParsedSchedule()

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        rows.drop(1).forEachIndexed { i, cells ->
            when (val result = readRow(cells, columns, cName, cDay, cStart)) {
                is RowResult.Accepted -> drafts += result.draft
                is RowResult.Skipped -> result.reason?.let { warnings += DraftWarning(i + 2, it) }
            }
        }
        return ParsedSchedule(drafts, warnings)
    }

    private fun readRow(
        cells: List<String>,
        columns: Columns,
        cName: Int,
        cDay: Int,
        cStart: Int
    ): RowResult {
        val name = cells.getOrNull(cName)?.trim().orEmpty()
        if (name.isEmpty()) return RowResult.Skipped(null)   // 空课名：静默跳过

        val day = dayIndexOf(cells.getOrNull(cDay).orEmpty(), pack)
        val start = cells.getOrNull(cStart)?.trim()?.toIntOrNull()
        if (day == null || start == null) return RowResult.Skipped("「$name」day/start 无法解析，已跳过")

        val end = columns["end"]?.let { cells.getOrNull(it)?.trim()?.toIntOrNull() } ?: start
        val weeksParsed = columns["weeks"]?.let { parseWeeks(cells.getOrNull(it).orEmpty(), totalWeeks, pack) }
        val weeks = weeksParsed ?: (1..totalWeeks).toList()
        val teacher = columns["teacher"]?.let { cells.getOrNull(it)?.trim() }.orEmpty()
        val room = columns["room"]?.let { cells.getOrNull(it)?.trim() }.orEmpty()

        return RowResult.Accepted(
            CourseDraft(
                name = name,
                teacher = teacher,
                room = room,
                dayOfWeek = day,
                startSection = start,
                endSection = end.coerceAtLeast(start),
                weeks = weeks,
                fieldScores = fieldScoresOf(weeksParsed != null, teacher, room)
            )
        )
    }

    /**
     * 列式 CSV 的字段来源全部是「表头列定位」，只有周次可能是整学期默认值。
     * 默认全周在教务导出里是常规语义，不构成疑点，所以同样给 0.9（来源标 INFERRED）。
     */
    private fun fieldScoresOf(weeksParsed: Boolean, teacher: String, room: String): Map<DraftField, FieldScore> {
        val scores = HashMap<DraftField, FieldScore>()
        scores[DraftField.NAME] = GenericFieldScorer.structural()
        scores[DraftField.DAY] = GenericFieldScorer.explicitLabel()
        scores[DraftField.SECTIONS] = GenericFieldScorer.explicitLabel()
        scores[DraftField.WEEKS] = if (weeksParsed) {
            GenericFieldScorer.structural()
        } else {
            GenericFieldScorer.defaulted()
        }
        if (teacher.isNotEmpty()) scores[DraftField.TEACHER] = GenericFieldScorer.explicitLabel()
        if (room.isNotEmpty()) scores[DraftField.ROOM] = GenericFieldScorer.explicitLabel()
        return scores
    }

    /** 按列名精确定位（表头已 trim + lowercase）。 */
    private class Columns(private val cells: List<String>) {
        operator fun get(name: String): Int? = cells.indexOf(name).takeIf { it >= 0 }
    }

    private sealed interface RowResult {
        class Accepted(val draft: CourseDraft) : RowResult
        /** [reason] 为 null 表示静默跳过（不产生警告）。 */
        class Skipped(val reason: String?) : RowResult
    }

    private companion object {
        val REQUIRED_COLUMNS = listOf("name", "day", "start", "end", "weeks")
    }
}
