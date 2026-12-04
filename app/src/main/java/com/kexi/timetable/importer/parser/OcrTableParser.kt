package com.kexi.timetable.importer.parser

import kotlin.math.abs
import com.kexi.timetable.importer.dayIndexOf

/**
 * OCR / PDF 文本块 → 二维网格。
 *
 * ## 为什么不用「节次锚点」
 *
 * 之前用最左列的「第1-2节」当行锚点，按 top 区间把块分到各行。问题是：
 * 一个格子里的文字有 4 行（课名/教师/周次/教室），而锚点间距只有 1~2 行高，
 * 内容必然溢出到下一个锚点 —— 表现为「一格拆成两条课」。
 *
 * ## 现在：按列聚类，用格子的 y 反推行
 *
 * ```
 * ① 表头行（星期词最多的那行）→ 每列的中心 x
 * ② 每个块按 x 归到最近的列
 * ③ 列内按**垂直间距**断组：一组 = 一个单元格（同一格的多行自然聚在一起）
 * ④ 所有单元格按 y 聚成行
 * ```
 *
 * 这样「一个格子有几行文字」完全由间距决定，不再受行高假设影响。
 *
 * 重写说明（P2-d）：四步各自成函数（[clusterRows] / [findHeader] / [splitByGap] / [assembleRows]），
 * 阈值计算抽成 [Metrics]。**判定细节原样保留**：表头命中 <3 个或列中心 <3 个直接放弃；
 * 间距阈值 `1.6×中位行高`（下限 8）、行容差 `1.2×中位行高`（下限 8）；
 * 列归属容差取「首两列中心距的一半」（下限 60），孤列容差 200。
 */
class OcrTableParser {

    fun toGrid(blocks: List<OcrBlock>): List<List<String>> {
        if (blocks.size < MIN_BLOCKS) return emptyList()

        val rows = clusterRows(blocks)
        val header = findHeader(rows) ?: return emptyList()
        val dayBlocks = rows[header].filter { dayIndexOf(it.text) != null }.sortedBy { it.left }
        val centers = dayBlocks.map { it.cx }
        if (centers.size < MIN_COLUMNS) return emptyList()

        val firstCenter = centers.first()
        val headerBottom = rows[header].maxOf { it.bottom }

        val grid = ArrayList<List<String>>()
        val head = MutableList(centers.size + 1) { "" }
        for (b in dayBlocks) {
            nearest(centers, b.cx)?.let { head[it + 1] = b.text }
        }
        grid += head

        val body = blocks.filter { it.cy > headerBottom }
        if (body.isEmpty()) return grid

        val metrics = Metrics.of(body)

        // 正文按列分组：落在列中心容差内的进对应列，在首列左边的进「节次侧列」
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
        cellsByCol += splitByGap(sideColumn.sortedBy { it.cy }, metrics.cellGap)
        for (i in centers.indices) {
            cellsByCol += splitByGap(perColumn[i].sortedBy { it.cy }, metrics.cellGap)
        }

        return assembleRows(cellsByCol, centers.size + 1, metrics.rowTol, grid)
    }

    // ---------------- ④ 单元格 → 行 ----------------

    private data class CellRef(val col: Int, val block: OcrBlock)

    /**
     * 把各列的单元格按 y 聚成「行」。
     *
     * 以每个未使用的单元格为行基准，向后吸收 `cy` 差 ≤ [rowTol] 的格子，
     * 同一列内多块用换行拼接；整行全空则丢弃。
     */
    private fun assembleRows(
        cellsByCol: List<List<OcrBlock>>,
        width: Int,
        rowTol: Int,
        seed: MutableList<List<String>>
    ): List<List<String>> {
        val grid = seed

        val allCells = ArrayList<CellRef>()
        cellsByCol.forEachIndexed { col, list -> list.forEach { allCells += CellRef(col, it) } }
        allCells.sortBy { it.block.cy }

        val used = BooleanArray(allCells.size)
        for (i in allCells.indices) {
            if (used[i]) continue

            val baseY = allCells[i].block.cy
            val line = MutableList(width) { "" }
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

    // ---------------- ③ 列内断组 ----------------

    /** 列内按垂直间距断组：间距大于阈值就认为换了一个单元格。 */
    private fun splitByGap(sorted: List<OcrBlock>, gap: Int): List<OcrBlock> {
        if (sorted.isEmpty()) return emptyList()

        val out = ArrayList<OcrBlock>()
        var current = mutableListOf(sorted[0])

        for (i in 1 until sorted.size) {
            val previous = current.last()
            if (sorted[i].top - previous.bottom <= gap) {
                current += sorted[i]
            } else {
                out += merge(current)
                current = mutableListOf(sorted[i])
            }
        }
        out += merge(current)
        return out
    }

    private fun merge(group: List<OcrBlock>): OcrBlock =
        if (group.size == 1) group[0]
        else OcrBlock(
            text = group.joinToString("\n") { it.text },
            left = group.minOf { it.left },
            top = group.minOf { it.top },
            right = group.maxOf { it.right },
            bottom = group.maxOf { it.bottom }
        )

    private fun join(old: String, add: String): String =
        if (old.isBlank()) add else "$old\n$add"

    // ---------------- ①② 表头与列 ----------------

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

    /** 命中星期词最多的一行；**少于 3 个就认不出表头**（猜出来的行列关系一定是错的）。 */
    private fun findHeader(rows: List<List<OcrBlock>>): Int? {
        var best = -1
        var bestHits = 0
        rows.forEachIndexed { i, row ->
            val hits = row.count { dayIndexOf(it.text) != null }
            if (hits > bestHits) {
                bestHits = hits
                best = i
            }
        }
        return best.takeIf { bestHits >= MIN_HEADER_HITS }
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

    /** 由正文行高推出的两个阈值：断格间距、聚行容差。 */
    private data class Metrics(val cellGap: Int, val rowTol: Int) {
        companion object {
            fun of(body: List<OcrBlock>): Metrics {
                val medianH = body.map { it.height }.sorted()[body.size / 2].coerceAtLeast(1)
                return Metrics(
                    cellGap = (medianH * 1.6f).toInt().coerceAtLeast(8),
                    rowTol = (medianH * 1.2f).toInt().coerceAtLeast(8)
                )
            }
        }
    }

    private companion object {
        const val MIN_BLOCKS = 4
        const val MIN_HEADER_HITS = 3
        const val MIN_COLUMNS = 3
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
data class DayCell(val day: Int, val text: String, val top: Int, val bottom: Int)

fun cellsByColumn(blocks: List<OcrBlock>): List<Pair<Int, String>> =
    dayCells(blocks).map { it.day to it.text }

/**
 * 同 [cellsByColumn]，但带上格子的 y 范围。
 *
 * 有些格子没有「(1-2节)」标记（被拆到上一格或漏识），只靠文字拿不到节次；
 * 有 y 就能用左侧「节次号」的纵坐标反推。
 */
fun dayCells(blocks: List<OcrBlock>): List<DayCell> {
    val buckets = columnBuckets(blocks)
    if (buckets.isEmpty()) return emptyList()

    val cells = ArrayList<DayCell>()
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
        // 本格是否已经读到过节次标记。一格文字多时会溢出到下一格的纵向范围，
        // 下一格的课名 y 落在上一格文字中间 —— 只靠「间距」分不开（间距为负）。
        var hasSectionMark = false

        fun flush() {
            if (buf.isNotBlank()) cells += DayCell(day, buf.toString(), top, bottom)
            buf.setLength(0)
            top = Int.MAX_VALUE
            bottom = Int.MIN_VALUE
            hasSectionMark = false
        }

        for (b in colBlocks) {
            val t = b.text.trim()
            if (t.isBlank()) continue

            val separated = lastBottom == Int.MIN_VALUE || b.top - lastBottom > gapThreshold
            // 已读过节次标记后再遇到课名 → 一定是新格（同格内不会出现第二个节次头）。
            if (looksLikeCourseName(t) && (buf.isEmpty() || separated || hasSectionMark)) {
                flush()
                buf.append(t)
                top = b.top
                bottom = b.bottom
            } else if (buf.isNotBlank()) {
                buf.append('\n').append(t)
                bottom = maxOf(bottom, b.bottom)
            }
            if (SECTION_MARK.containsMatchIn(t)) hasSectionMark = true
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
fun columnTexts(blocks: List<OcrBlock>): List<Pair<Int, String>> =
    columnBuckets(blocks).map { (day, list) ->
        day to list.joinToString("\n") { it.text.trim() }
    }

/** 表头 → 7 列，把每个块按 x 归到最近的一列（表头块不算正文）。 */
private fun columnBuckets(blocks: List<OcrBlock>): List<Pair<Int, List<OcrBlock>>> {
    if (blocks.size < 6) return emptyList()
    val header = headerBlocks(blocks)?.takeIf { it.size >= 3 } ?: return emptyList()

    val days = header.map { dayIndexOf(it.text)!! }
    val centers = header.map { it.cx }
    val headerBottom = header.maxOf { it.bottom }

    // 列边界：用「相邻两列中心的中点」，首列左边界放开到 0，末列右边界放开到无穷
    val los = IntArray(centers.size)
    val his = IntArray(centers.size)
    for (i in centers.indices) {
        los[i] = if (i == 0) (centers[i] - (centers[1] - centers[0]) / 2).coerceAtLeast(0)
        else (centers[i - 1] + centers[i]) / 2
        his[i] = if (i == centers.lastIndex) Int.MAX_VALUE
        else (centers[i] + centers[i + 1]) / 2
    }

    // 一次遍历分桶。
    //
    // 原来是 `for (列) blocks.filter { ... }`：7 列 × N 块，一个 200 块的页面要做
    // 1400 次判定，且每列都重复调用 `dayIndexOf` 与 `top > headerBottom`。
    // 现在「是否表头词 / 是否在表头之上」只判一次，再把 x 与各列区间比对。
    //
    // 边界语义严格沿用原来：`cx in lo..hi` 是**闭区间**，相邻列的中点像素会同时落在
    // 两列区间里（原实现也会两次收进同一块）。这里用 `inRange` 而不是「首个命中即止」，
    // 就是为了保持这个既有行为 —— 去重看着更"干净"，但会改变格子内容。
    val buckets = Array(centers.size) { ArrayList<OcrBlock>() }
    for (b in blocks) {
        if (b.top <= headerBottom) continue
        if (dayIndexOf(b.text) != null) continue
        val x = b.cx
        for (i in centers.indices) {
            if (x >= los[i] && x <= his[i]) buckets[i] += b
        }
    }

    return days.indices.map { i -> days[i] to buckets[i].sortedBy { it.top } }
}

/**
 * 取出表头块（按 x 排序）。
 *
 * 正文里也有以「一/二/三…」结尾的行，不能拿「最小 top」当表头起点。
 * 按 y 相邻聚成几组，取人最多的一组当表头（正常是 7 个星期词）。
 */
private fun headerBlocks(blocks: List<OcrBlock>): List<OcrBlock>? {
    val candidates = blocks.filter { dayIndexOf(it.text) != null }
    if (candidates.size < 3) return null

    val groups = ArrayList<MutableList<OcrBlock>>()
    for (b in candidates.sortedBy { it.top }) {
        val g = groups.lastOrNull()
        val tol = (maxOf(b.height, g?.lastOrNull()?.height ?: b.height)) * 2
        if (g == null || b.top - g.last().top > tol) groups += mutableListOf(b) else g += b
    }
    return (groups.maxByOrNull { it.size } ?: return null).sortedBy { it.left }
}

/** 节次标记：`(1-2节)` / `第3节`。只用于判断「本格已经出现过节次头」。 */
private val SECTION_MARK = Regex(
    "[（(]?\\s*第?\\s*\\d{1,2}\\s*[-~—–至]\\s*\\d{1,2}\\s*节|[（(]?\\s*第\\s*\\d{1,2}\\s*节"
)

/** 课名行：没有字段分隔符、不是括号开头的节次行、不是纯数字/时间，长度 ≥4 且含中文。 */
private fun looksLikeCourseName(raw: String): Boolean {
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
