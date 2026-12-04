package com.kexi.timetable.importer.parser

import com.kexi.timetable.domain.time.WeekDayNames
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.Confidence
import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.FieldScore
import com.kexi.timetable.importer.FieldSource
import com.kexi.timetable.importer.dayIndexOf
import com.kexi.timetable.importer.DraftWarning
import com.kexi.timetable.importer.ParsedSchedule
import com.kexi.timetable.importer.rule.RulePack

/**
 * **所有表格类输入的公共出口**：HTML 表格、docx 表格、OCR 网格都走这里。
 *
 * 流程：
 *  1. 找表头行（命中星期词最多的那行）→ 建立「列 → 星期」映射
 *  2. 找节次列（表头左侧、数据行里节次标记最多的一列）
 *  3. 逐格解析，一格多课按「课名行 + 元数据行」交替切开
 *  4. 格子没有节次标记时，按行位置推断，并**降级为 YELLOW**
 *
 * 第 4 步的警告文案是整个设计的缩影 —— **能猜，但要说出来**。
 *
 * 重写说明（P2-c）：四个阶段显式化为 [locateHeader] / [locateSectionColumn] /
 * [resolveRowRanges] / [readGrid]，rowspan 去重抽成 [mergeAdjacent]。
 * **判定细节原样保留**：表头取「命中列数最多」且**并列时取靠前**的那行；
 * 节次列候选按 `hits + 表头关键词加分` 打分、初始基线是 1（所以 0 命中的列不会被选）；
 * 推断出的节次一律 YELLOW，且文案带具体节次区间。
 */
class TableGridParser(
    private val totalWeeks: Int = 25,
    private val maxSection: Int = 15,
    private val scheme: SectionScheme? = null,
    private val pack: RulePack = RulePack.GENERAL
) {

    companion object {
        val DAY_HEADER = Regex("星期[一二三四五六日天]")
        private val TIME_RANGE = Regex("(\\d{1,2})[:：](\\d{2})\\s*[-~—–至]\\s*(\\d{1,2})[:：](\\d{2})")
        private val SECTION_HEADER_HINTS = listOf("节次", "时间", "时段", "课次", "节")
        private val BARE_RANGE = Regex("^(\\d{1,2})\\s*[-~—–]\\s*(\\d{1,2})$")
    }

    /** `星期一` / `周一` / `礼拜一` / 单字 `一` → 1..7 */
    fun dayOf(text: String): Int? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if (DAY_HEADER.containsMatchIn(t)) return dayIndexOf(t.last().toString(), pack)
        // 「一二三四五六日天」多一个「天」（「礼拜天」的容错），
        // 前七个字必须来自 WeekDayNames.SINGLE，否则又是第 12 处硬编码。
        if (t.length <= 3 && t.last() in WeekDayNames.SINGLE + "天") {
            return dayIndexOf(t.last().toString(), pack)
        }
        return null
    }

    fun parse(cells: List<List<String>>): ParsedSchedule {
        if (cells.isEmpty()) {
            return ParsedSchedule(warnings = listOf(DraftWarning(0, "表格是空的")))
        }
        val width = cells.maxOfOrNull { it.size } ?: 0
        if (width < 2) {
            return ParsedSchedule(warnings = listOf(DraftWarning(0, "表格只有一列，不像课表")))
        }
        // 统一成矩形：短行补空串
        val grid = cells.map { row -> List(width) { row.getOrNull(it).orEmpty() } }

        // ── 1) 表头行 ──
        val header = locateHeader(grid)
            ?: return ParsedSchedule(
                warnings = listOf(DraftWarning(0, "没找到星期表头（星期一…星期日），无法按列定位"))
            )

        // ── 2) 节次列 ──
        val dataRows = (header.index + 1 until grid.size).toList()
        val sectionCol = locateSectionColumn(grid, header, dataRows)

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        // 行 → 节次 + 是否可靠（可靠 = 来自节次列，不是兜底行号）
        val rowRanges = resolveRowRanges(grid, sectionCol, dataRows)

        // ── 3) 逐格解析 ──
        for (row in dataRows) {
            // 表头续行（只有「节次」两个字、其余全空）不是数据行
            if (header.dayCols.keys.all { grid[row].getOrNull(it).orEmpty().isBlank() }) continue

            val rowRange = rowRanges.ranges.getValue(row)
            for ((col, day) in header.dayCols) {
                val text = grid[row].getOrNull(col).orEmpty()
                if (text.isBlank()) continue

                for (cc in parseCellText(text, totalWeeks, pack)) {
                    // 被切碎的元数据（`/场地:2-217`、`教学班组成`）不是课，别塞给用户
                    if (isMetaFragment(cc.name)) continue

                    // 格子里没写节次、且这一行本身也没有可靠的节次来源 → 属于推断
                    val inferred = cc.range == null && rowRanges.reliable[row] != true
                    val range = clampRange(cc.range ?: rowRange, cc.name, row, warnings)

                    drafts += CourseDraft(
                        name = cc.name,
                        teacher = cc.teacher,
                        room = cc.room,
                        dayOfWeek = day,
                        startSection = range.first,
                        endSection = range.last,
                        weeks = cc.weeks ?: (1..totalWeeks).toList(),
                        confidence = if (inferred) Confidence.YELLOW else Confidence.GREEN,
                        issues = if (inferred) listOf(inferredIssue(range)) else emptyList(),
                        fieldScores = fieldScoresOf(cc, inferred)
                    )
                }
            }
        }

        // ── 4) 合并 rowspan 展开造成的重复 ──
        val merged = mergeAdjacent(drafts)

        if (merged.isEmpty()) {
            warnings += DraftWarning(0, "表格里没解析出课程，可能不是课表结构")
        }
        return ParsedSchedule(merged, warnings)
    }

    // ---------------- 1) 表头 ----------------

    private data class Header(val index: Int, val dayCols: Map<Int, Int>)

    /** 命中星期词最多的那一行；并列时保留**靠前**的一行（与原实现一致）。 */
    private fun locateHeader(grid: List<List<String>>): Header? {
        var best = Header(-1, emptyMap())
        grid.forEachIndexed { i, row ->
            val map = HashMap<Int, Int>()
            row.forEachIndexed { c, cell -> dayOf(cell)?.let { map[c] = it } }
            if (map.size > best.dayCols.size) best = Header(i, map)
        }
        return best.takeIf { it.dayCols.size >= 2 }
    }

    // ---------------- 2) 节次列 ----------------

    /**
     * 在表头左侧找节次列：命中数 + 表头关键词加分，**基线是 1**。
     *
     * 基线 1 的含义：一个「数据行里完全没有节次标记」的列不会被选为节次列
     * （除非它的表头带「节次/时间」这类关键词，那也只有 1 分，仍然打不过基线）。
     */
    private fun locateSectionColumn(
        grid: List<List<String>>,
        header: Header,
        dataRows: List<Int>
    ): Int? {
        var sectionCol: Int? = null
        var bestScore = 1

        for (c in 0 until header.dayCols.keys.min()) {
            val hits = dataRows.count { sectionOfRow(grid[it].getOrNull(c).orEmpty()) != null }
            val bonus = if (SECTION_HEADER_HINTS.any { header.cell(grid, c, it) }) 1 else 0
            if (hits + bonus > bestScore) {
                bestScore = hits + bonus
                sectionCol = c
            }
        }
        return sectionCol
    }

    private fun Header.cell(grid: List<List<String>>, col: Int, hint: String): Boolean {
        val headerCell = grid[index].getOrNull(col).orEmpty()
        return headerCell.contains(hint)
    }

    // ---------------- 行 → 节次 ----------------

    private data class RowRanges(
        val ranges: Map<Int, IntRange>,
        val reliable: Map<Int, Boolean>
    )

    /**
     * 每行的节次区间。
     *
     * 有节次列时：优先读该列；读不出来才退回「行号」（第几个数据行 = 第几节）。
     * 无节次列时：全部退回行号，且标记为不可靠 → 逐格解析时会降级成 YELLOW。
     */
    private fun resolveRowRanges(
        grid: List<List<String>>,
        sectionCol: Int?,
        dataRows: List<Int>
    ): RowRanges {
        val ranges = HashMap<Int, IntRange>()
        val reliable = HashMap<Int, Boolean>()

        dataRows.forEachIndexed { seq, row ->
            val cellText = sectionCol?.let { grid[row].getOrNull(it).orEmpty() }.orEmpty()
            val fromCell = sectionOfRow(cellText)
            ranges[row] = fromCell ?: (seq + 1)..(seq + 1)
            reliable[row] = fromCell != null
        }
        return RowRanges(ranges, reliable)
    }

    /**
     * 节次裁剪。
     *
     * 尾部超界 → 记一条警告并裁到 `maxSection`；
     * 起点小于 1 → 抬到 1（**不记警告**）。两条都与重写前一致。
     */
    private fun clampRange(
        range: IntRange,
        name: String,
        row: Int,
        warnings: MutableList<DraftWarning>
    ): IntRange {
        var r = range
        if (r.last > maxSection) {
            warnings += DraftWarning(
                row + 1,
                "「$name」节次 ${r.first}-${r.last} 超出范围(1-$maxSection)，已裁剪"
            )
            r = r.first.coerceIn(1, maxSection)..maxSection
        }
        if (r.first < 1) r = 1..r.last
        return r
    }

    private fun inferredIssue(range: IntRange): String =
        "无节次标记，按第 ${range.first}-${range.last} 节推断，请在校对页确认"

    /**
     * 补上表格层才知道来源的字段分：星期来自列定位，节次可能来自行位置推断。
     *
     * 只有「格子里确实写了周次」时 CellText 才给出 0.9；未标周次按整学期处理是教务表的
     * 常规语义（不是疑点），所以这里补 0.9 而不是低分，否则所有无周次表格都会整体变黄。
     */
    private fun fieldScoresOf(cc: CellCourse, inferred: Boolean): Map<DraftField, FieldScore> {
        val scores = HashMap<DraftField, FieldScore>(cc.fieldScores)
        scores[DraftField.DAY] = GenericFieldScorer.explicitLabel()
        // 0.9 / HEURISTIC 没有等价具名入口（structural 是 RULE_TAG），保留内联。
        scores.putIfAbsent(DraftField.NAME, FieldScore(0.9f, FieldSource.HEURISTIC))
        when {
            cc.range != null -> Unit // CellText 已按「格内节次标记」给出 0.95
            inferred -> scores[DraftField.SECTIONS] = GenericFieldScorer.inferred()
            else -> scores.putIfAbsent(DraftField.SECTIONS, GenericFieldScorer.explicitLabel())
        }
        scores.putIfAbsent(DraftField.WEEKS, GenericFieldScorer.defaulted())
        // 教师/教室为空（表里本来没有这一列）不打分：缺列 ≠ 低置信
        return scores
    }

    // ---------------- 4) 相邻合并 ----------------

    /**
     * 同一列、同一门课、相邻节次 → 并成一段。
     *
     * 两个来源：rowspan 铺平后每行都有同一格的内容；以及教务表把一门课
     * 按小节逐行列出（第1节、第2节各一行）。
     *
     * 合并时若原条目是 YELLOW，推断文案会**按合并后的区间重写**，否则保留原 issues。
     */
    private fun mergeAdjacent(list: List<CourseDraft>): List<CourseDraft> {
        val out = ArrayList<CourseDraft>()

        for (d in list.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }))) {
            val last = out.lastOrNull()
            if (last == null || !canMerge(last, d)) {
                out += d
                continue
            }
            out[out.lastIndex] = last.copy(
                endSection = d.endSection,
                weeks = (last.weeks + d.weeks).distinct().sorted(),
                issues = if (last.confidence == Confidence.YELLOW) {
                    listOf(inferredIssue(last.startSection..d.endSection))
                } else {
                    last.issues
                }
            )
        }
        return out
    }

    private fun canMerge(last: CourseDraft, next: CourseDraft): Boolean =
        last.dayOfWeek == next.dayOfWeek &&
            last.name == next.name &&
            last.room == next.room &&
            last.teacher == next.teacher &&
            last.endSection + 1 == next.startSection

    // ---------------- 节次列单元格 ----------------

    /** 节次列单元格：`第1节` / `1` / `1-2` / `08:00-08:45` / `第一大节` */
    private fun sectionOfRow(text: String): IntRange? {
        if (text.isBlank()) return null

        sectionOf(text, pack)?.let { return it }

        TIME_RANGE.find(text)?.let { m ->
            val start = m.minutesAt(1, 2) ?: return@let
            val end = m.minutesAt(3, 4) ?: return@let
            if (end <= start) return@let

            val slots = scheme?.effectiveSlots()?.filter { it.kind == 0 }.orEmpty()
            if (slots.isEmpty()) return@let

            val first = slots.firstOrNull { start >= it.startMinute && start < it.endMinute } ?: return@let
            val span = slots.count { it.startMinute < end && it.endMinute > start }.coerceAtLeast(1)
            val last = (first.idx + span - 1).coerceAtMost(maxSection)
            return first.idx..last
        }

        // 裸区间 `1-2`（没有「节」字，教务表常见）
        BARE_RANGE.find(text.trim())?.let { m ->
            val a = m.groupValues[1].toIntOrNull() ?: return@let
            val b = m.groupValues[2].toIntOrNull() ?: return@let
            if (a in 1..maxSection && b in a..maxSection) return a..b
        }

        // 裸数字
        text.trim().toIntOrNull()?.let { if (it in 1..maxSection) return it..it }
        return null
    }

    private fun MatchResult.minutesAt(h: Int, m: Int): Int? {
        val hour = groupValues[h].toIntOrNull() ?: return null
        val minute = groupValues[m].toIntOrNull() ?: return null
        return hour * 60 + minute
    }
}
