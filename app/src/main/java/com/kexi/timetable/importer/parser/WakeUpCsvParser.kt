package com.kexi.timetable.importer.parser

import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.dayIndexOf
import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.DraftWarning
import com.kexi.timetable.importer.FieldScore
import com.kexi.timetable.importer.ParsedSchedule
import com.kexi.timetable.importer.parseWeeks
import com.kexi.timetable.importer.rule.RulePack

/**
 * 兼容 WakeUp课程表 的 CSV 导出。
 *
 * 识别条件：内容同时含「课程名称」与「开始节数」。
 * 分隔符按表头嗅探（和 WakeUp 原版一致）：`课程名称;星期` → `;`，`课程名称\t星期` → `\t`，默认 `,`。
 *
 * 中文 Excel 导出的 CSV 默认是 GBK，编码在 [com.kexi.timetable.importer.ImportRepository.decodeText] 里处理。
 *
 * 重写说明（P2-b）：列定位收成 [Header]，行解析收成 [readRow]。
 * **行为细节原样保留**：
 * - 表头**不做** lowercase（与 [CsvParser] 不同），列名必须原样匹配；
 * - 只有表头一行数据都没有时返回空草稿且**无警告**（不是"缺列"警告）；
 * - 缺 name/day/start 三列之一才返回 [MISSING_COLUMNS] 警告，且 `index = 1`；
 * - 周次不可解析时**记 issue 并按全部周处理**。
 */
class WakeUpCsvParser(
    private val totalWeeks: Int = 25,
    private val pack: RulePack = RulePack.GENERAL
) : TextParser {

    override fun canParse(content: String): Boolean =
        content.contains("课程名称") && content.contains("开始节数")

    override fun parse(content: String): ParsedSchedule {
        // 按**表头行里实际出现的分隔符**判定，而不是匹配「课程名称;星期」这个精确串。
        //
        // 原写法只认半角分号与制表符两种形态。中文输入法下最常见的全角
        // 「课程名称；星期；开始节数」匹配不上，落到 else 分支按逗号切 ——
        // 整行被当成 1 列（实测 3 列 → 1 列），后续 `indexOf("开始节数")` 返回 -1，
        // 报「缺列」而整份文件导入失败。
        //
        // 顺序与 ChineseCsvParser 保持一致：半角分号 > 全角分号 > 制表符 > 逗号。
        val head = content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val delimiter = when {
            head.contains(';') -> ';'
            head.contains('；') -> '；'
            head.contains('\t') -> '\t'
            else -> ','
        }

        val rows = splitCsvRows(content, delimiter)
        if (rows.isEmpty()) return ParsedSchedule()

        val header = Header(rows.first().map { it.trim() })
        val cName = header.find("课程名称", "课程名", "名称")
        val cDay = header.find("星期", "星期几", "周几")
        val cStart = header.find("开始节数", "开始节")

        if (cName == null || cDay == null || cStart == null) {
            return ParsedSchedule(warnings = listOf(DraftWarning(1, MISSING_COLUMNS)))
        }

        val cEnd = header.find("结束节数", "结束节")
        val cTeacher = header.find("老师", "教师", "任课教师")
        val cRoom = header.find("地点", "教室", "上课地点")
        val cWeeks = header.find("周数", "周次", "上课周")

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        rows.drop(1).forEachIndexed { i, cells ->
            when (val result = readRow(
                cells = cells,
                cName = cName, cDay = cDay, cStart = cStart,
                cEnd = cEnd, cTeacher = cTeacher, cRoom = cRoom, cWeeks = cWeeks
            )) {
                is RowResult.Accepted -> drafts += result.draft
                is RowResult.Skipped -> result.reason?.let { warnings += DraftWarning(i + 2, it) }
            }
        }
        return ParsedSchedule(drafts, warnings)
    }

    private fun readRow(
        cells: List<String>,
        cName: Int, cDay: Int, cStart: Int,
        cEnd: Int?, cTeacher: Int?, cRoom: Int?, cWeeks: Int?
    ): RowResult {
        val name = cells.getOrNull(cName)?.trim().orEmpty()
        if (name.isEmpty()) return RowResult.Skipped(null)

        val day = dayIndexOf(cells.getOrNull(cDay).orEmpty(), pack)
        val start = cells.getOrNull(cStart)?.trim()?.toIntOrNull()
        if (day == null || start == null) {
            return RowResult.Skipped("「$name」星期/开始节数无法解析，已跳过")
        }

        val end = cEnd?.let { cells.getOrNull(it)?.trim()?.toIntOrNull() } ?: start
        val weeksRaw = cWeeks?.let { cells.getOrNull(it)?.trim() }.orEmpty()
        val weeks = parseWeeks(weeksRaw, totalWeeks, pack)
        val teacher = cTeacher?.let { cells.getOrNull(it)?.trim() }.orEmpty()
        val room = cRoom?.let { cells.getOrNull(it)?.trim() }.orEmpty()

        return RowResult.Accepted(
            CourseDraft(
                name = name,
                teacher = teacher,
                room = room,
                dayOfWeek = day,
                startSection = start,
                endSection = end.coerceAtLeast(start),
                weeks = weeks ?: (1..totalWeeks).toList(),
                issues = if (weeksRaw.isNotEmpty() && weeks == null) {
                    listOf("周次「$weeksRaw」无法解析，已按全部周处理")
                } else emptyList(),
                fieldScores = fieldScoresOf(weeksRaw, weeks != null, teacher, room)
            )
        )
    }

    /**
     * WakeUp 导出的列位置是表头的显式定义 → structural。
     * 周次列写了但解析不出来是真实疑点（与本解析器的 issue 一致）→ 0.5；
     * 周次列缺失（整学期）是常规语义，仍给 structural。
     */
    private fun fieldScoresOf(
        weeksRaw: String,
        weeksParsed: Boolean,
        teacher: String,
        room: String
    ): Map<DraftField, FieldScore> {
        val scores = LinkedHashMap<DraftField, FieldScore>()
        scores[DraftField.NAME] = GenericFieldScorer.structural()
        scores[DraftField.DAY] = GenericFieldScorer.structural()
        scores[DraftField.SECTIONS] = GenericFieldScorer.structural()
        scores[DraftField.WEEKS] = when {
            weeksParsed -> GenericFieldScorer.structural()
            weeksRaw.isNotEmpty() -> GenericFieldScorer.inferred().let {
                it.copy(note = "周次「$weeksRaw」无法解析")
            }
            // 缺周次列 / 整列留空 = 整学期，常规语义（与 CsvParser 同一取舍）
            else -> GenericFieldScorer.defaulted()
        }
        // 空列不是低置信：表里本来没有这位教师/这个地点。
        if (teacher.isNotEmpty()) scores[DraftField.TEACHER] = GenericFieldScorer.structural()
        if (room.isNotEmpty()) scores[DraftField.ROOM] = GenericFieldScorer.structural()
        return scores
    }

    /** 表头定位：**精确匹配**，重复列名取最后一个（与原实现的 `associate` 一致）。 */
    private class Header(cells: List<String>) {
        private val index: Map<String, Int> = cells.withIndex().associate { (i, h) -> h to i }

        fun find(vararg names: String): Int? = names.firstNotNullOfOrNull { index[it] }
    }

    private sealed interface RowResult {
        class Accepted(val draft: CourseDraft) : RowResult
        class Skipped(val reason: String?) : RowResult
    }

    private companion object {
        const val MISSING_COLUMNS = "表头缺少必要列（课程名称/星期/开始节数）"
    }
}
