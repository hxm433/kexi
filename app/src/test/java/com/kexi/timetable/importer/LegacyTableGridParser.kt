package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.dayIndexOf
import com.kexi.timetable.importer.parser.isMetaFragment
import com.kexi.timetable.importer.parser.parseCellText
import com.kexi.timetable.importer.parser.sectionOf

/*
 * 【测试专用 · 对照实现】原文逐字复制自
 *   app/src/main/java/com/kexi/timetable/importer/parser/TableGridParser.kt
 * 仅改类名，逻辑一字未改。不得修改。
 */

class LegacyTableGridParser(
    private val totalWeeks: Int = 25,
    private val maxSection: Int = 15,
    private val scheme: SectionScheme? = null
) {

    companion object {
        val DAY_HEADER = Regex("星期[一二三四五六日天]")
        private val TIME_RANGE = Regex("(\\d{1,2})[:：](\\d{2})\\s*[-~—–至]\\s*(\\d{1,2})[:：](\\d{2})")
        private val SECTION_HEADER_HINTS = listOf("节次", "时间", "时段", "课次", "节")
    }

    /** `星期一` / `周一` / `礼拜一` / 单字 `一` → 1..7 */
    fun dayOf(text: String): Int? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if (DAY_HEADER.containsMatchIn(t)) return dayIndexOf(t.last().toString())
        if (t.length <= 3 && t.last() in "一二三四五六日天") return dayIndexOf(t.last().toString())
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
        val grid = cells.map { row -> List(width) { row.getOrNull(it).orEmpty() } }

        // ── 1) 表头行 ──
        var headerIdx = -1
        var dayCols: Map<Int, Int> = emptyMap()
        grid.forEachIndexed { i, row ->
            val map = HashMap<Int, Int>()
            row.forEachIndexed { c, cell -> dayOf(cell)?.let { map[c] = it } }
            if (map.size > dayCols.size) {
                dayCols = map
                headerIdx = i
            }
        }
        if (dayCols.size < 2) {
            return ParsedSchedule(
                warnings = listOf(DraftWarning(0, "没找到星期表头（星期一…星期日），无法按列定位"))
            )
        }

        // ── 2) 节次列 ──
        val firstDayCol = dayCols.keys.min()
        val dataRows = (headerIdx + 1 until grid.size).toList()
        var sectionCol: Int? = null
        var bestHit = 1
        for (c in 0 until firstDayCol) {
            val header = grid[headerIdx].getOrNull(c).orEmpty()
            val hits = dataRows.count { sectionOfRow(grid[it].getOrNull(c).orEmpty()) != null }
            val bonus = if (SECTION_HEADER_HINTS.any { header.contains(it) }) 1 else 0
            if (hits + bonus > bestHit) {
                bestHit = hits + bonus
                sectionCol = c
            }
        }

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        // 行 → 节次。`reliable[r]` 表示这一行的节次来自**节次列**（不是兜底行号）。
        // 有节次列时格子没写「第几节」是正常的，不该降级成存疑。
        val rowRanges = HashMap<Int, IntRange>()
        val rowReliable = HashMap<Int, Boolean>()
        dataRows.forEachIndexed { seq, r ->
            val cellText = sectionCol?.let { grid[r].getOrNull(it).orEmpty() }.orEmpty()
            val fromCell = sectionOfRow(cellText)
            rowRanges[r] = fromCell ?: (seq + 1)..(seq + 1)
            rowReliable[r] = fromCell != null
        }

        // ── 3) 逐格解析 ──
        dataRows.forEach { r ->
            val rowRange = rowRanges.getValue(r)
            // 表头续行（只有「节次」两个字、其余全空）不是数据行
            if (dayCols.keys.all { grid[r].getOrNull(it).orEmpty().isBlank() }) return@forEach

            for ((col, day) in dayCols) {
                val text = grid[r].getOrNull(col).orEmpty()
                if (text.isBlank()) continue
                val parsed = parseCellText(text, totalWeeks)
                if (parsed.isEmpty()) continue

                for (cc in parsed) {
                    // 被切碎的元数据（`/场地:2-217`、`教学班组成`）不是课，别塞给用户
                    if (isMetaFragment(cc.name)) continue
                    val inferred = cc.range == null && rowReliable[r] != true
                    var range = cc.range ?: rowRange
                    if (range.last > maxSection) {
                        warnings += DraftWarning(r + 1, "「${cc.name}」节次 ${range.first}-${range.last} 超出范围(1-$maxSection)，已裁剪")
                        range = range.first.coerceIn(1, maxSection)..maxSection
                    }
                    if (range.first < 1) range = 1..range.last

                    drafts += CourseDraft(
                        name = cc.name,
                        teacher = cc.teacher,
                        room = cc.room,
                        dayOfWeek = day,
                        startSection = range.first,
                        endSection = range.last,
                        weeks = cc.weeks ?: (1..totalWeeks).toList(),
                        confidence = if (inferred) Confidence.YELLOW else Confidence.GREEN,
                        issues = if (inferred) {
                            listOf("无节次标记，按第 ${range.first}-${range.last} 节推断，请在校对页确认")
                        } else emptyList()
                    )
                }
            }
        }

        // ── 4) 合并 rowspan 展开造成的重复（同列同名相邻） ──
        val merged = mergeAdjacent(drafts)

        if (merged.isEmpty()) {
            warnings += DraftWarning(0, "表格里没解析出课程，可能不是课表结构")
        }
        return ParsedSchedule(merged, warnings)
    }

    /**
     * 同一列、同一门课、相邻节次 → 并成一段。
     *
     * 两个来源：rowspan 铺平后每行都有同一格的内容；以及教务表把一门课
     * 按小节逐行列出（第1节、第2节各一行）。
     */
    private fun mergeAdjacent(list: List<CourseDraft>): List<CourseDraft> {
        val out = ArrayList<CourseDraft>()
        for (d in list.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }))) {
            val last = out.lastOrNull()
            if (last != null && last.dayOfWeek == d.dayOfWeek && last.name == d.name &&
                last.room == d.room && last.teacher == d.teacher &&
                last.endSection + 1 == d.startSection
            ) {
                out[out.lastIndex] = last.copy(
                    endSection = d.endSection,
                    weeks = (last.weeks + d.weeks).distinct().sorted(),
                    issues = if (last.confidence == Confidence.YELLOW) {
                        listOf("无节次标记，按第 ${last.startSection}-${d.endSection} 节推断，请在校对页确认")
                    } else last.issues
                )
            } else {
                out += d
            }
        }
        return out
    }

    /** 节次列单元格：`第1节` / `1` / `1-2` / `08:00-08:45` / `第一大节` */
    private fun sectionOfRow(text: String): IntRange? {
        if (text.isBlank()) return null
        sectionOf(text)?.let { return it }

        TIME_RANGE.find(text)?.let { m ->
            val sh = m.groupValues[1].toIntOrNull() ?: return@let
            val sm = m.groupValues[2].toIntOrNull() ?: return@let
            val eh = m.groupValues[3].toIntOrNull() ?: return@let
            val em = m.groupValues[4].toIntOrNull() ?: return@let
            val start = sh * 60 + sm
            val end = eh * 60 + em
            if (end <= start) return@let
            val slots = scheme?.effectiveSlots()?.filter { it.kind == 0 }.orEmpty()
            if (slots.isEmpty()) return@let
            val first = slots.firstOrNull { start >= it.startMinute && start < it.endMinute } ?: return@let
            val span = slots.count { it.startMinute < end && it.endMinute > start }.coerceAtLeast(1)
            return first.idx..(first.idx + span - 1)
        }

        // 裸区间 `1-2`（没有「节」字，教务表常见）
        Regex("^(\\d{1,2})\\s*[-~—–]\\s*(\\d{1,2})$").find(text.trim())?.let { m ->
            val a = m.groupValues[1].toIntOrNull() ?: return@let
            val b = m.groupValues[2].toIntOrNull() ?: return@let
            if (a in 1..maxSection && b in a..maxSection) return a..b
        }

        // 裸数字
        text.trim().toIntOrNull()?.let { if (it in 1..maxSection) return it..it }
        return null
    }
}
