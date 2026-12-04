package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.OcrBlock
import com.kexi.timetable.importer.dayIndexOf
import kotlin.math.abs

/*
 * 【测试专用 · 对照实现】原文逐字复制自
 *   app/src/main/java/com/kexi/timetable/importer/parser/OcrTableParser.kt
 * 仅把类名 / 顶层函数名加 legacy 前缀，逻辑一字未改。不得修改。
 */

class LegacyOcrTableParser {

    fun toGrid(blocks: List<OcrBlock>): List<List<String>> {
        if (blocks.size < 4) return emptyList()

        // ── ① 表头 ──
        val rows = clusterRows(blocks)
        var headerIdx = -1
        var headerHits = 0
        rows.forEachIndexed { i, row ->
            val hits = row.count { dayIndexOf(it.text) != null }
            if (hits > headerHits) {
                headerHits = hits
                headerIdx = i
            }
        }
        // 认不出星期表头就不猜了 —— 猜出来的行列关系一定是错的
        if (headerHits < 3) return emptyList()

        val dayBlocks = rows[headerIdx]
            .filter { dayIndexOf(it.text) != null }
            .sortedBy { it.left }
        val centers = dayBlocks.map { it.cx }
        if (centers.size < 3) return emptyList()

        val firstCenter = centers.first()
        val headerBottom = rows[headerIdx].maxOf { it.bottom }

        val grid = ArrayList<List<String>>()
        val head = MutableList(centers.size + 1) { "" }
        dayBlocks.forEach { b ->
            nearest(centers, b.cx)?.let { head[it + 1] = b.text }
        }
        grid += head

        // ── ② 正文按列分组 ──
        val body = blocks.filter { it.cy > headerBottom }
        if (body.isEmpty()) return grid

        val medianH = body.map { it.height }.sorted()[body.size / 2].coerceAtLeast(1)
        val cellGap = (medianH * 1.6f).toInt().coerceAtLeast(8)
        val rowTol = (medianH * 1.2f).toInt().coerceAtLeast(8)

        val perColumn = Array(centers.size) { ArrayList<OcrBlock>() }
        val sideColumn = ArrayList<OcrBlock>()
        for (b in body) {
            val idx = nearest(centers, b.cx)
            when {
                idx != null -> perColumn[idx] += b
                b.cx < firstCenter -> sideColumn += b
            }
        }

        // 第 0 列 = 节次 / 时间列
        val cellsByCol = ArrayList<List<OcrBlock>>(centers.size + 1)
        cellsByCol += splitByGap(sideColumn.sortedBy { it.cy }, cellGap)
        for (i in centers.indices) {
            cellsByCol += splitByGap(perColumn[i].sortedBy { it.cy }, cellGap)
        }

        // ── ③ 单元格按 y 聚成行 ──
        data class CellRef(val col: Int, val block: OcrBlock)

        val allCells = ArrayList<CellRef>()
        cellsByCol.forEachIndexed { col, list -> list.forEach { allCells += CellRef(col, it) } }
        allCells.sortBy { it.block.cy }

        val used = BooleanArray(allCells.size)
        for (i in allCells.indices) {
            if (used[i]) continue
            val baseY = allCells[i].block.cy
            val line = MutableList(centers.size + 1) { "" }
            for (j in i until allCells.size) {
                if (used[j]) continue
                val c = allCells[j]
                if (c.block.cy - baseY > rowTol) break
                used[j] = true
                line[c.col] = join(line[c.col], c.block.text)
            }
            if (line.any { it.isNotBlank() }) grid += line
        }
        return grid
    }

    /** 列内按垂直间距断组：间距大于阈值就认为换了一个单元格。 */
    private fun splitByGap(sorted: List<OcrBlock>, gap: Int): List<OcrBlock> {
        if (sorted.isEmpty()) return emptyList()
        val out = ArrayList<OcrBlock>()
        var cur = mutableListOf(sorted[0])
        for (i in 1 until sorted.size) {
            val prev = cur.last()
            if (sorted[i].top - prev.bottom <= gap) cur += sorted[i]
            else {
                out += merge(cur)
                cur = mutableListOf(sorted[i])
            }
        }
        out += merge(cur)
        return out
    }

    private fun merge(g: List<OcrBlock>): OcrBlock =
        if (g.size == 1) g[0]
        else OcrBlock(
            text = g.joinToString("\n") { it.text },
            left = g.minOf { it.left },
            top = g.minOf { it.top },
            right = g.maxOf { it.right },
            bottom = g.maxOf { it.bottom }
        )

    private fun join(old: String, add: String): String =
        if (old.isBlank()) add else "$old\n$add"

    /** y 聚类成视觉行（只用于找表头）。 */
    private fun clusterRows(blocks: List<OcrBlock>): List<List<OcrBlock>> {
        val sorted = blocks.sortedBy { it.cy }
        val medianH = sorted.map { it.height }.sorted()[sorted.size / 2].coerceAtLeast(1)
        val tol = (medianH * 0.6f).toInt().coerceAtLeast(6)

        val rows = ArrayList<MutableList<OcrBlock>>()
        for (b in sorted) {
            val last = rows.lastOrNull()
            if (last != null && abs(last.map { it.cy }.average().toInt() - b.cy) <= tol) {
                last += b
            } else {
                rows += mutableListOf(b)
            }
        }
        return rows.map { row -> row.sortedBy { it.left } }
    }

    /** 最近的列；超出半列宽就认为不属于任何列（比如节次列）。 */
    private fun nearest(centers: List<Int>, x: Int): Int? {
        var best = -1
        var bestDist = Int.MAX_VALUE
        centers.forEachIndexed { i, c ->
            val d = abs(c - x)
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        if (best < 0) return null
        val tolerance = if (centers.size >= 2) (centers[1] - centers[0]) / 2 else 200
        return if (bestDist <= tolerance.coerceAtLeast(60)) best else null
    }
}

/**
 * 按「星期列」把 OCR 行聚成单元格，直接产出「第几天 + 格子文本」。
 *
 * 教务课表 PDF 的典型形态是**合并单元格**：一个格子横跨 2 节课、里面 7~8 行
 * （课名 / (1-2节)1-8周 / 校区 / 场地 / 教师 / 教学班 / 考核方式…）。
 * 走「行 × 列」的网格重建时，这些行会被拆成 7~8 个独立单元，看起来像
 * 「同一格有 7 门课」—— 实测 38 门课全落在同一格，导入后整张表全是冲突。
 *
 * 这里换一个更贴近文档结构的做法：**以「课名行」为界切分**。
 * 课名行 = 不含 `:` `/` `(` 且长度 ≥4 的中文行；其余行都归属上一个课名。
 */
data class legacyDayCell(val day: Int, val text: String, val top: Int, val bottom: Int)

fun legacyCellsByColumn(blocks: List<OcrBlock>): List<Pair<Int, String>> =
    legacyDayCells(blocks).map { it.day to it.text }

/**
 * 同 [legacyCellsByColumn]，但带上格子的 y 范围。
 *
 * 有些格子没有「(1-2节)」标记（被拆到上一格或漏识），只靠文字拿不到节次；
 * 有 y 就能用左侧「节次号」的纵坐标反推。
 */
fun legacyDayCells(blocks: List<OcrBlock>): List<legacyDayCell> {
    val buckets = legacyColumnBuckets(blocks)
    if (buckets.isEmpty()) return emptyList()

    val cells = ArrayList<legacyDayCell>()
    for ((day, colBlocks) in buckets) {
        val buf = StringBuilder()
        var top = Int.MAX_VALUE
        var bottom = Int.MIN_VALUE

        // 换格判据：不是「看起来像课名」就换，而是**跟上一行拉开了距离**才算新格。
        // 真实课表里「（C）★」「指导（II）★」这类续行也带 ★，按名字断会把一门课劈成两半，
        // 前半截没有「(1-2节)」标记，整门课就被丢掉了。
        val medH = colBlocks.map { it.height }.sorted().getOrNull(colBlocks.size / 2) ?: 12
        val gapThreshold = (medH * 1.8f).toInt().coerceAtLeast(16)
        var lastBottom = Int.MIN_VALUE

        fun flush() {
            if (buf.isNotBlank()) cells += legacyDayCell(day, buf.toString(), top, bottom)
            buf.setLength(0)
            top = Int.MAX_VALUE
            bottom = Int.MIN_VALUE
        }

        for (b in colBlocks) {
            val t = b.text.trim()
            if (t.isBlank()) continue
            val separated = lastBottom == Int.MIN_VALUE || b.top - lastBottom > gapThreshold
            if (legacyLooksLikeCourseName(t) && (buf.isEmpty() || separated)) {
                flush()
                buf.append(t)
                top = b.top
                bottom = b.bottom
            } else if (buf.isNotBlank()) {
                buf.append('\n').append(t)
                bottom = maxOf(bottom, b.bottom)
            }
            lastBottom = b.bottom
        }
        flush()
    }
    return cells
}

/**
 * 每一列的**全部文本**（不切格，直接按 y 顺序拼）。
 *
 * 切格是按「课名行」断句的：课名若被上一格吞掉，整门课就丢了。
 * 把整列文本再走一遍语义解析可以补回来，代价是可能重复（调用方按
 * 课名+星期+起始节去重）。两者互补，比只走一条召回高。
 */
fun legacyColumnTexts(blocks: List<OcrBlock>): List<Pair<Int, String>> =
    legacyColumnBuckets(blocks).map { (day, list) ->
        day to list.joinToString("\n") { it.text.trim() }
    }

/** 表头 → 7 列，把每个块按 x 归到最近的一列（表头块不算正文）。 */
private fun legacyColumnBuckets(blocks: List<OcrBlock>): List<Pair<Int, List<OcrBlock>>> {
    if (blocks.size < 6) return emptyList()

    // 正文里也有以「一/二/三…」结尾的行，不能拿「最小 top」当表头起点。
    // 按 y 相邻聚成几组，取人最多的一组当表头（正常是 7 个星期词）。
    val headerBlocks = blocks.filter { dayIndexOf(it.text) != null }
    if (headerBlocks.size < 3) return emptyList()
    val groups = ArrayList<MutableList<OcrBlock>>()
    for (b in headerBlocks.sortedBy { it.top }) {
        val g = groups.lastOrNull()
        val tol = (maxOf(b.height, g?.lastOrNull()?.height ?: b.height)) * 2
        if (g == null || b.top - g.last().top > tol) groups += mutableListOf(b) else g += b
    }
    val header = (groups.maxByOrNull { it.size } ?: return emptyList()).sortedBy { it.left }
    if (header.size < 3) return emptyList()

    val days = header.map { dayIndexOf(it.text)!! }
    val centers = header.map { it.cx }
    val headerBottom = header.maxOf { it.bottom }

    val out = ArrayList<Pair<Int, List<OcrBlock>>>(centers.size)
    for (i in centers.indices) {
        val lo = if (i == 0) (centers[i] - (centers[1] - centers[0]) / 2).coerceAtLeast(0)
        else (centers[i - 1] + centers[i]) / 2
        val hi = if (i == centers.lastIndex) Int.MAX_VALUE
        else (centers[i] + centers[i + 1]) / 2
        val col = blocks
            .filter { it.top > headerBottom && it.cx in lo..hi && dayIndexOf(it.text) == null }
            .sortedBy { it.top }
        out += days[i] to col
    }
    return out
}

/** 课名行：没有字段分隔符、不是括号开头的节次行、不是纯数字/时间，长度 ≥4 且含中文。 */
private fun legacyLooksLikeCourseName(raw: String): Boolean {
    val t = raw.trim()
    // 教务系统常给课名加「★」「○」「△」标记：「光学★」只有 3 个字，
    // 按长度阈值会被当成元数据行，整格课就丢了。
    if (t.any { it == '★' || it == '☆' || it == '○' || it == '△' }) return true
    if (t.length < 4) return false
    if (t.startsWith("(") || t.startsWith("（")) return false
    if (t.any { it == ':' || it == '：' || it == '/' || it == ';' || it == '；' }) return false
    if (t.count { it.isDigit() } * 2 >= t.length) return false
    return t.any { it in '\u4e00'..'\u9fff' }
}
