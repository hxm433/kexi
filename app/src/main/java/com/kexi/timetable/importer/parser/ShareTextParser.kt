package com.kexi.timetable.importer.parser

import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.DraftWarning
import com.kexi.timetable.importer.FieldScore
import com.kexi.timetable.importer.ParsedSchedule
import com.kexi.timetable.importer.parseWeeks
import com.kexi.timetable.importer.rule.RulePack

/** 文本类解析器的统一接口 —— 加一种新格式只要写一个 `canParse` + `parse`。 */
interface TextParser {
    fun canParse(content: String): Boolean
    fun parse(content: String): ParsedSchedule
}

/**
 * 分享文本：每行 7 段，`|` 分隔。
 *
 * ```
 * 高等数学|张伟|教三201|1|1|2|1-16
 * ```
 *
 * 字段顺序：课名 | 老师 | 地点 | 星期 | 开始节 | 结束节 | 周次
 *
 * 识别条件取前 10 个非空行，**多数行**按 `|` 分割 ≥6 段就算命中（单行文件另行放行）。
 * 单行字段不足 → 生成带行号的警告并跳过该行，**不整体失败**。
 *
 * 重写说明（P2-e）：行解析收成 [readLine]，四种跳过原因用 [LineResult] 表达。
 * **行为细节原样保留**：阈值是「≥2 行合规且合规数占一半以上」；`|` 段数 <6 才跳过
 * （6 段允许缺周次列）；`day` 必须在 1..7；周次不可解析时**不记警告**直接按全部周。
 */
class ShareTextParser(
    private val totalWeeks: Int = 25,
    private val pack: RulePack = RulePack.GENERAL
) : TextParser {

    override fun canParse(content: String): Boolean {
        // 以前要求「前 3 个非空行全部合规」，一条坏行就把整份文件拒掉。
        // 现在按比例判断：多数行是竖线分隔就按分享文本处理，坏行在 parse 里跳过并给警告。
        val lines = content.lineSequence().filter { it.isNotBlank() }.take(PROBE_LINES).toList()
        if (lines.isEmpty()) return false
        val structured = lines.count { line -> line.count { it == '|' } + 1 >= MIN_CELLS }
        return (structured >= 2 && structured * 2 >= lines.size) ||
            (lines.size == 1 && structured == 1)
    }

    override fun parse(content: String): ParsedSchedule {
        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        content.lineSequence().forEachIndexed { i, raw ->
            when (val result = readLine(raw, i + 1)) {
                is LineResult.Accepted -> drafts += result.draft
                is LineResult.Skipped -> warnings += DraftWarning(result.lineNo, result.reason)
                LineResult.Ignored -> Unit
            }
        }
        return ParsedSchedule(drafts, warnings)
    }

    private fun readLine(raw: String, lineNo: Int): LineResult {
        val line = raw.trim()
        if (line.isEmpty()) return LineResult.Ignored

        val cells = line.split('|').map { it.trim() }
        if (cells.size < MIN_CELLS) {
            return LineResult.Skipped(lineNo, "字段数不足（${cells.size}/7），已跳过")
        }

        val name = cells[0]
        if (name.isEmpty()) return LineResult.Skipped(lineNo, "课名为空，已跳过")

        val day = cells[3].toIntOrNull()
        val start = cells[4].toIntOrNull()
        if (day == null || start == null || day !in 1..7) {
            return LineResult.Skipped(lineNo, "星期/节次无法解析，已跳过")
        }

        val end = cells.getOrNull(5)?.toIntOrNull() ?: start
        val weeksCells = cells.getOrNull(6)
        val weeksParsed = weeksCells?.let { parseWeeks(it, totalWeeks, pack) }
        val weeks = weeksParsed ?: (1..totalWeeks).toList()
        val teacher = cells.getOrNull(1).orEmpty()
        val room = cells.getOrNull(2).orEmpty()

        // `|` 分成的 7 段就是固定列定义，字段由列位置直接定位 → structural。
        // 周次分三态：解析成功 = 有值；写了但解析不出来 = 真实疑点（推断分）；
        // 缺列 = 整学期默认值（常规语义，不拉黄条）。
        val scores = LinkedHashMap<DraftField, FieldScore>()
        scores[DraftField.NAME] = GenericFieldScorer.structural()
        scores[DraftField.DAY] = GenericFieldScorer.structural()
        scores[DraftField.SECTIONS] = GenericFieldScorer.structural()
        scores[DraftField.WEEKS] = when {
            weeksParsed != null -> GenericFieldScorer.structural()
            !weeksCells.isNullOrBlank() -> GenericFieldScorer.inferred()
            else -> GenericFieldScorer.defaulted()
        }
        // 空列（没填老师/地点）不是「低置信」，只是没有这个信息，故不打分。
        if (teacher.isNotEmpty()) scores[DraftField.TEACHER] = GenericFieldScorer.structural()
        if (room.isNotEmpty()) scores[DraftField.ROOM] = GenericFieldScorer.structural()

        return LineResult.Accepted(
            CourseDraft(
                name = name,
                teacher = teacher,
                room = room,
                dayOfWeek = day,
                startSection = start,
                endSection = end.coerceAtLeast(start),
                weeks = weeks,
                fieldScores = scores
            )
        )
    }

    private sealed interface LineResult {
        class Accepted(val draft: CourseDraft) : LineResult
        class Skipped(val lineNo: Int, val reason: String) : LineResult
        object Ignored : LineResult
    }

    private companion object {
        const val PROBE_LINES = 10
        const val MIN_CELLS = 6
    }
}
