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
 * 中文表头的通用 CSV。
 *
 * 教务系统和各类课表 App 导出的 CSV 表头五花八门，但字段就那几个：
 *
 * ```csv
 * 星期,课程名称,节次,教师,学分,周次,上课地点
 * 课程名称;星期;节次;老师;地点;周数
 * 课程,星期,节次
 * ```
 *
 * 关键差异是「节次」可能合并成一列（`1-2` / `第3-4节`），也可能是
 * 「开始节数 + 结束节数」两列 —— 两种都吃。
 *
 * 它在解析器链里排在 [WakeUpCsvParser] 之后：[WakeUpCsvParser] 专治
 * 「课程名称 + 开始节数」这种严格表头，剩下的中文表头都归这里。
 *
 * 重写说明（P2-b）：列定位收成 [Header.find]，行解析收成 [readRow]。
 * **行为细节原样保留**：列名先精确匹配、再退化成「包含且长度差 ≤4」的模糊匹配；
 * 分隔符嗅探顺序是「分号优先于制表符」（与 [CsvParser] 相反，别统一）；
 * 周次不可解析时**记 issue 并按全部周处理**，不是静默兜底。
 */
class ChineseCsvParser(
    private val totalWeeks: Int = 25,
    private val pack: RulePack = RulePack.GENERAL
) : TextParser {

    override fun canParse(content: String): Boolean {
        val head = content.lineSequence().firstOrNull { it.isNotBlank() } ?: return false
        if (!head.contains("星期") && !head.contains("周几")) return false
        return NAME_COLS.any { head.contains(it) }
    }

    override fun parse(content: String): ParsedSchedule {
        val head = content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        // 注意顺序：分号（含全角）优先，其次制表符，最后逗号。
        //
        // 这里必须返回**实际检测到的那个字符**。原实现检测了全角 `；` 却固定返回半角 `;`，
        // 于是「课程名称；星期；节次」这种全角分隔的表头会被当成一整列切不开，
        // `Header.find("星期")` 找不到 → 整个文件解析为空。实测：3 列被切成 1 列。
        // 半角优先仅在两种分号同时出现时生效（此时文件本身混用了分隔符，属坏数据）。
        val delimiter = when {
            head.contains(';') -> ';'
            head.contains('；') -> '；'
            head.contains('\t') -> '\t'
            else -> ','
        }

        val rows = splitCsvRows(content, delimiter)
        if (rows.size < 2) return ParsedSchedule()

        val header = Header(rows.first().map { it.trim() })
        val cName = header.find(*NAME_COLS) ?: return ParsedSchedule()
        val cDay = header.find("星期", "周几", "星期几") ?: return ParsedSchedule()

        val cSection = header.find("节次", "节数", "节")
        val cStart = header.find("开始节数", "开始节", "起始节")
        val cEnd = header.find("结束节数", "结束节", "终止节")
        val cTeacher = header.find("老师", "教师", "任课教师")
        val cRoom = header.find("地点", "教室", "上课地点", "上课教室")
        val cWeeks = header.find("周数", "周次", "上课周")

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        rows.drop(1).forEachIndexed { i, cells ->
            val read = readRow(
                cells = cells,
                cName = cName, cDay = cDay,
                cSection = cSection, cStart = cStart, cEnd = cEnd,
                cTeacher = cTeacher, cRoom = cRoom, cWeeks = cWeeks
            )
            when (read) {
                is RowResult.Accepted -> drafts += read.draft
                is RowResult.Skipped -> read.reason?.let { warnings += DraftWarning(i + 2, it) }
            }
        }
        return ParsedSchedule(drafts, warnings)
    }

    private fun readRow(
        cells: List<String>,
        cName: Int, cDay: Int,
        cSection: Int?, cStart: Int?, cEnd: Int?,
        cTeacher: Int?, cRoom: Int?, cWeeks: Int?
    ): RowResult {
        val name = cells.getOrNull(cName)?.trim().orEmpty()
        if (name.isEmpty()) return RowResult.Skipped(null)

        val day = dayIndexOf(cells.getOrNull(cDay).orEmpty(), pack)
            ?: return RowResult.Skipped("「$name」星期无法解析，已跳过")

        val range = sectionRange(cells, cSection, cStart, cEnd)
            ?: return RowResult.Skipped("「$name」节次无法解析，已跳过")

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
                startSection = range.first,
                endSection = range.last,
                weeks = weeks ?: (1..totalWeeks).toList(),
                issues = if (weeksRaw.isNotBlank() && weeks == null) {
                    listOf("周次「$weeksRaw」无法解析，已按全部周处理")
                } else emptyList(),
                fieldScores = fieldScoresOf(weeksRaw, weeks != null, teacher, room)
            )
        )
    }

    /**
     * 周次列写了但解析不出来 = 真实疑点（与本解析器的 issue 一致），给 0.5；
     * 周次列缺失（整学期）是常规语义，给 0.9。
     */
    private fun fieldScoresOf(
        weeksRaw: String,
        weeksParsed: Boolean,
        teacher: String,
        room: String
    ): Map<DraftField, FieldScore> {
        val scores = HashMap<DraftField, FieldScore>()
        scores[DraftField.NAME] = GenericFieldScorer.structural()
        scores[DraftField.DAY] = GenericFieldScorer.explicitLabel()
        scores[DraftField.SECTIONS] = GenericFieldScorer.explicitLabel()
        scores[DraftField.WEEKS] = when {
            weeksParsed -> GenericFieldScorer.structural()
            // 「有值但解析不出来」没有等价具名入口（0.5 / HEURISTIC 且带原因），保留内联。
            weeksRaw.isNotBlank() -> FieldScore(0.5f, FieldSource.HEURISTIC, "周次无法解析")
            else -> GenericFieldScorer.defaulted()
        }
        if (teacher.isNotEmpty()) scores[DraftField.TEACHER] = GenericFieldScorer.explicitLabel()
        if (room.isNotEmpty()) scores[DraftField.ROOM] = GenericFieldScorer.explicitLabel()
        return scores
    }

    /**
     * 优先用合并的「节次」列；**该列解析不出来时仍退到「开始/结束节数」两列**
     * （如果表里同时有这两组列的话），最后才判定失败。
     */
    private fun sectionRange(cells: List<String>, cSection: Int?, cStart: Int?, cEnd: Int?): IntRange? {
        if (cSection != null) {
            parseSection(cells.getOrNull(cSection).orEmpty())?.let { return it }
        }
        val start = cStart?.let { cells.getOrNull(it)?.trim()?.toIntOrNull() } ?: return null
        val end = cEnd?.let { cells.getOrNull(it)?.trim()?.toIntOrNull() }
        return start..(end ?: start)
    }

    /**
     * 单列节次文本 → 节次区间。
     *
     * 三级降级：`sectionOf`（认「第3-4节」这类中文标记）→ 裸区间 `3-4` → 单个数字。
     * 区间上限 20，越界视为无法解析（教务课表不会超过 20 节）。
     */
    private fun parseSection(raw: String): IntRange? {
        val s = raw.trim()
        if (s.isEmpty()) return null

        sectionOf(s, pack)?.let { return it }

        BARE_RANGE.find(s)?.let { m ->
            val from = m.groupValues[1].toIntOrNull() ?: return@let
            val to = m.groupValues[2].toIntOrNull() ?: return@let
            if (from in 1..20 && to in from..20) return from..to
        }

        s.toIntOrNull()?.let { if (it in 1..20) return it..it }
        return null
    }

    /** 表头定位：先精确，再「包含且长度差 ≤4」的模糊匹配。 */
    private class Header(private val cells: List<String>) {
        fun find(vararg names: String): Int? {
            for (n in names) {
                val i = cells.indexOf(n)
                if (i >= 0) return i
            }
            for (n in names) {
                val i = cells.indexOfFirst { it.contains(n) && it.length <= n.length + 4 }
                if (i >= 0) return i
            }
            return null
        }
    }

    private sealed interface RowResult {
        class Accepted(val draft: CourseDraft) : RowResult
        class Skipped(val reason: String?) : RowResult
    }

    private companion object {
        val NAME_COLS = arrayOf("课程名称", "课程名", "课程", "名称", "科目")
        val BARE_RANGE = Regex("(\\d{1,2})\\s*[-~—–至]\\s*(\\d{1,2})")
    }
}
