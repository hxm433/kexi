package com.kexi.timetable.importer.parser

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 表格提取：HTML `<table>` 与 DOCX `w:tbl` → 规整二维文本。
 *
 * 教务导出的课表千奇百怪，但骨架都是「一行 = 一段时间，一列 = 一天」。
 * 这里只干一件事：**展开 rowspan / colspan / vMerge**，把合并单元格铺平成网格，
 * 剩下的交给 [TableGridParser]。
 *
 * 重写说明（P2-a）：拆解仍是「读原始单元格 → 铺平」，但把原来内联在
 * [expand] 里的三处「补格 + 搬值」收成一个 `put`，并把悬垂的合并状态做成
 * [Carry] 值对象；判定顺序、越界行为、覆盖优先级与重写前逐字一致
 * （见 `ParserEquivalenceTest`）。
 */
object GridExtract {

    /** 一个还没铺完的合并单元格：内容 + 还需要向下覆盖的行数（不含当前行）。 */
    private data class Carry(val text: String, val remaining: Int)

    /** 原始单元格（展开前）。 */
    private data class RawCell(
        val text: String,
        val rowspan: Int = 1,
        val colspan: Int = 1,
        val mergeContinue: Boolean = false
    )

    // ---------------- HTML ----------------

    fun fromHtml(html: String): List<List<String>> {
        val tables = findAll("<table[^>]*>(.*?)</table>", html).map { it[0] }
        if (tables.isEmpty()) return emptyList()

        val parsed = tables.map { table ->
            findAll("<tr[^>]*>(.*?)</tr>", table).map { tr ->
                findAll("<t[dh]([^>]*)>(.*?)</t[dh]>", tr[0]).map { (attrs, body) ->
                    RawCell(
                        text = clean(body),
                        rowspan = attr(attrs, "rowspan"),
                        colspan = attr(attrs, "colspan")
                    )
                }
            }
        }
        // 取单元格最多的那张表（教务页面常带导航表格）
        val best = parsed.maxByOrNull { rows -> rows.sumOf { it.size } } ?: return emptyList()
        return expand(best)
    }

    // ---------------- DOCX ----------------

    /** 手写 OOXML：`w:tbl / w:tr / w:tc / w:gridSpan / w:vMerge`，不引第三方库。 */
    fun fromDocx(bytes: ByteArray): List<List<String>> {
        val doc = readDocumentXml(bytes) ?: return emptyList()
        val tbl = TABLE_RE.find(doc)?.value ?: doc

        val rows = findAllDotted("<w:tr[ >].*?</w:tr>", tbl).map { tr ->
            findAllDotted("<w:tc[ >].*?</w:tc>", tr).map { tc ->
                val props = TC_PROPS_RE.find(tc)?.value.orEmpty()
                val span = GRID_SPAN_RE.find(props)?.groupValues?.get(1)?.toIntOrNull() ?: 1
                val verticalMerge = props.contains("<w:vMerge")
                val restarts = props.contains("w:val=\"restart\"")
                val text = W_T_RE.findAll(tc).joinToString("\n") { it.groupValues[1] }
                    .let(::unescapeXml)
                    .trim()
                RawCell(
                    text = text,
                    colspan = span,
                    // vMerge 只有非 restart 的那几格才是「继承上一格」
                    mergeContinue = verticalMerge && !restarts
                )
            }
        }
        return expand(rows)
    }

    /** 从 docx（zip）里取出 `word/document.xml`；找不到就返回 null。 */
    /**
     * XLSX 表格提取。
     *
     * ## 为什么不用 Apache POI
     *
     * POI 完整包 10 MB 以上，而 xlsx 本质是 zip + 几个 XML。
     * 只需读三样东西：
     * - `xl/sharedStrings.xml`：共享字符串表（单元格 `t="s"` 时值是下标）
     * - `xl/worksheets/sheet1.xml`：单元格位置与值
     * - `xl/worksheets/sheet1.xml` 里的 `<mergeCells>`：合并区域
     *
     * ## 三个必须处理的坑（实测）
     *
     * 1. **`t="s"` 是下标不是文本**：不查 sharedStrings 会把课程名读成「0」「1」「2」。
     * 2. **空单元格会被省略**：xlsx 里没有值的格直接不写 `<c>`，所以必须按 `r="C7"`
     *    里的列号定位，不能按出现顺序累加 —— 否则整行左移。
     * 3. **合并单元格**：课表的「上午/下午」表头常是合并格，需按 `<mergeCells>` 展开，
     *    否则表头只出现在第一列。
     *
     * 产出交给 [expand] 铺平，与 docx/html 走同一条网格路径。
     */
    fun fromXlsx(bytes: ByteArray): List<List<String>> {
        var shared = emptyList<String>()
        var workbook: String? = null
        var rels: String? = null
        // zip 里读到的所有工作表，key 是**规范化的包内路径**（不带前导 `/`）
        val sheets = LinkedHashMap<String, String>()

        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                when {
                    entry.name == "xl/sharedStrings.xml" ->
                        shared = parseSharedStrings(zip.readBytes().toString(Charsets.UTF_8))
                    entry.name == "xl/workbook.xml" ->
                        workbook = zip.readBytes().toString(Charsets.UTF_8)
                    entry.name == "xl/_rels/workbook.xml.rels" ->
                        rels = zip.readBytes().toString(Charsets.UTF_8)
                    // 不写死 `sheet1.xml`：表名由 workbook.xml 的 r:id 决定，
                    // 不同导出工具会命名成 sheet.xml / sheet2.xml 等。
                    entry.name.startsWith("xl/worksheets/") && entry.name.endsWith(".xml") ->
                        sheets[normalizePath(entry.name)] = zip.readBytes().toString(Charsets.UTF_8)
                }
                entry = zip.nextEntry
            }
        }
        // 按 workbook.xml 的工作表顺序逐个试，**优先选像课表的那张**。
        //
        // 为什么不是「取第一张非空的」：教务导出的 xlsx 常把「说明 / 填表须知」
        // 放在第一张，它也有文字（标题、注意事项），非空但完全不是课表 ——
        // 取它会让用户看到一张只有一句话的校对页。
        // 判据按可靠性排序：有星期表头 > 至少两列 > 两行以上 > 第一张非空。
        var fallback: List<List<String>>? = null
        for (xml in candidateSheets(workbook, rels, sheets)) {
            val grid = expand(parseSheet(xml, shared))
            if (grid.isEmpty()) continue
            // xlsx 的行宽天然可能不齐（末尾的空单元格会被省略），
            // 而下游 TableGridParser 按列号取「星期 / 节次」，宽度不齐会读错列。
            // 这里统一右侧补空，保证矩形 —— 与 HTML 表格的语义一致。
            val w = grid.maxOf { it.size }
            val rect = grid.map { r -> if (r.size == w) r else r + List(w - r.size) { "" } }
            if (fallback == null) fallback = rect
            if (looksLikeTimetable(rect)) return rect
        }
        return fallback ?: emptyList()
    }

    /**
     * 判断一张表是不是课表：命中星期表头，或至少有 2 列且有 3 行。
     *
     * 只用列数当判据不够 —— 「说明」表若写成两列（项目 / 内容）也会误判，
     * 所以星期表头的优先级最高；没有表头时才退到形状判断。
     */
    private fun looksLikeTimetable(grid: List<List<String>>): Boolean {
        val days = grid.sumOf { row -> row.count { DAY_HEADER_LITE.containsMatchIn(it) } }
        if (days >= 2) return true
        val width = grid.maxOfOrNull { it.size } ?: 0
        return width >= 2 && grid.size >= 3
    }

    private val DAY_HEADER_LITE = Regex("星期[一二三四五六日天]|周[一二三四五六日天]")

    /**
     * 候选工作表 XML，按 workbook.xml 里声明的顺序排列，隐藏表排到最后。
     *
     * 关系链是两跳：`workbook.xml` 的 `<sheet r:id="rId2">` → `workbook.xml.rels`
     * 里 `Id="rId2"` 的 `Target` → 实际包内路径。跳不过去就用文件名兜底，
     * 因为不同导出工具既可能写 `Target="/xl/worksheets/sheet2.xml"`（绝对），
     * 也可能写 `Target="worksheets/sheet2.xml"`（相对 `xl/`）。
     */
    private fun candidateSheets(
        workbook: String?,
        rels: String?,
        sheets: Map<String, String>
    ): List<String> {
        if (sheets.isEmpty()) return emptyList()

        // rels 里 Target 与 Id 的属性顺序不固定，正则不能假设谁在前
        val idToPath = HashMap<String, String>()
        rels?.let { r ->
            REL_TAG.findAll(r).forEach { tag ->
                val attrs = tag.value
                val target = ATTR_TARGET.find(attrs)?.groupValues?.get(1) ?: return@forEach
                val id = ATTR_ID.find(attrs)?.groupValues?.get(1) ?: return@forEach
                idToPath[id] = normalizePath(
                    if (target.startsWith("/")) target else "xl/$target"
                )
            }
        }

        val ordered = ArrayList<String>()
        val hidden = ArrayList<String>()
        workbook?.let { w ->
            SHEET_RE.findAll(w).forEach { m ->
                val attrs = m.groupValues[1]
                val rid = ATTR_RID.find(attrs)?.groupValues?.get(1) ?: return@forEach
                val path = idToPath[rid] ?: return@forEach
                if (!sheets.containsKey(path)) return@forEach
                if (ATTR_STATE.find(attrs)?.groupValues?.get(1) == "hidden") {
                    hidden += path
                } else {
                    ordered += path
                }
            }
        }
        // workbook.xml 缺失或全部映射失败时，退回按文件名自然顺序（sheet1、sheet2…）
        if (ordered.isEmpty() && hidden.isEmpty()) {
            return sheets.keys.sortedWith(NATURAL).mapNotNull { sheets[it] }
        }
        val fromWorkbook = ordered + hidden
        // workbook 里没提到的表（极少数生成器会漏）接在后面，避免整份文件读不出来
        val rest = sheets.keys.filter { it !in fromWorkbook }.sortedWith(NATURAL)
        return (fromWorkbook + rest).mapNotNull { sheets[it] }
    }

    /** `xl/worksheets/sheet1.xml` → 同名；`/xl/...` 去掉前导斜杠；`./` 段直接去掉。 */
    private fun normalizePath(path: String): String =
        path.trim().removePrefix("/").replace("./", "")

    /** `sheet2` 排在 `sheet10` 前面，字典序会反。 */
    private val NATURAL = Comparator<String> { a, b ->
        val na = Regex("(\\d+)").findAll(a).map { it.value.toIntOrNull() ?: 0 }.toList()
        val nb = Regex("(\\d+)").findAll(b).map { it.value.toIntOrNull() ?: 0 }.toList()
        for (i in 0 until minOf(na.size, nb.size)) {
            if (na[i] != nb[i]) return@Comparator na[i].compareTo(nb[i])
        }
        if (na.size != nb.size) return@Comparator na.size.compareTo(nb.size)
        a.compareTo(b)
    }

    private val SHEET_RE = Regex("<sheet\\s([^>]*?)/?>")
    private val ATTR_RID = Regex("""r:id="([^"]*)"""")
    private val ATTR_STATE = Regex("""state="([^"]*)"""")
    private val REL_TAG = Regex("<Relationship\\s[^>]*?/?>")
    private val ATTR_TARGET = Regex("""Target="([^"]*)"""")
    private val ATTR_ID = Regex("""\bId="([^"]*)"""")

    /** `<si><t>文本</t></si>` 或富文本 `<si><r><t>a</t></r><r><t>b</t></r></si>`。 */
    private fun parseSharedStrings(xml: String): List<String> =
        findAllDotted("<si[ >].*?</si>", xml).map { si ->
            // 富文本要拼所有 <t>，只取第一个会丢字。
            // 注意：这里必须用 `<t>`，不能用 docx 的 `<w:t>` —— 两者前缀不同，
            // 混用会导致 sharedStrings 全部解析为空，课程名变成空字符串。
            XLSX_T_RE.findAll(si).joinToString("") { it.groupValues[1] }.let(::unescapeXml)
        }

    private val V_RE = Regex("<v[^>]*>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)
    private val IS_T_RE = Regex("<is>.*?<t[^>]*>(.*?)</t>.*?</is>", RegexOption.DOT_MATCHES_ALL)
    private val MERGE_RE = Regex("""<mergeCell\s[^>]*ref="([A-Z]+)(\d+):([A-Z]+)(\d+)"[^>]*/>""")

    private fun parseSheet(xml: String, shared: List<String>): List<List<RawCell>> {
        // 1) 先收集合并区域：(起始行, 起始列) -> (跨行, 跨列)
        val merges = HashMap<Pair<Int, Int>, Pair<Int, Int>>()
        MERGE_RE.findAll(xml).forEach { m ->
            val c1 = colIndex(m.groupValues[1]); val r1 = m.groupValues[2].toInt() - 1
            val c2 = colIndex(m.groupValues[3]); val r2 = m.groupValues[4].toInt() - 1
            merges[r1 to c1] = (r2 - r1 + 1) to (c2 - c1 + 1)
        }
        // 被合并覆盖的从属格，需要标记为 mergeContinue
        val covered = HashSet<Pair<Int, Int>>()
        merges.forEach { (start, span) ->
            for (dr in 0 until span.first) for (dc in 0 until span.second) {
                if (dr != 0 || dc != 0) covered.add((start.first + dr) to (start.second + dc))
            }
        }

        // 2) 按行聚合。行号来自 `r="A1"`，不能按出现顺序数 —— 空行会被省略
        val byRow = sortedMapOf<Int, MutableMap<Int, String>>()
        ALL_CELLS.findAll(xml).forEach { m ->
            val attrs = m.groupValues[1]
            val inner = m.groupValues[2]
            // r="C7" → 列 C、行 7；t="s" 表示值在 sharedStrings 里
            val ref = ATTR_REF.find(attrs)?.groupValues?.get(1) ?: return@forEach
            val colRef = ref.takeWhile { it in 'A'..'Z' }
            val rowRef = ref.dropWhile { it in 'A'..'Z' }
            val type = ATTR_TYPE.find(attrs)?.groupValues?.get(1)
            val r = (rowRef.toIntOrNull() ?: return@forEach) - 1
            val c = colIndex(colRef)
            val raw = V_RE.find(inner)?.groupValues?.get(1)
                ?: IS_T_RE.find(inner)?.groupValues?.get(1)
            val text = when {
                raw == null -> ""
                // t="s" → 下标；不查表就会把课程名读成数字
                type == "s" -> shared.getOrNull(raw.trim().toIntOrNull() ?: -1).orEmpty()
                type == "inlineStr" -> unescapeXml(raw)
                type == "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                else -> unescapeXml(raw)
            }.trim()
            byRow.getOrPut(r) { HashMap() }[c] = text
        }
        if (byRow.isEmpty()) return emptyList()

        // 3) 铺成等宽矩形；列号缺失处留空串
        val maxRow = byRow.lastKey()
        val maxCol = byRow.values.flatMap { it.keys }.maxOrNull() ?: return emptyList()
        val out = ArrayList<List<RawCell>>(maxRow + 1)
        for (r in 0..maxRow) {
            val cells = byRow[r] ?: HashMap()
            val row = ArrayList<RawCell>(maxCol + 1)
            for (c in 0..maxCol) {
                val span = merges[r to c]
                row += RawCell(
                    text = cells[c].orEmpty(),
                    rowspan = span?.first ?: 1,
                    colspan = span?.second ?: 1,
                    mergeContinue = (r to c) in covered
                )
            }
            out += row
        }
        return out
    }

    /** `"C7"` → 2（0 基列号）。 */
    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch !in 'A'..'Z') break
            n = n * 26 + (ch - 'A' + 1)
        }
        return (n - 1).coerceAtLeast(0)
    }

    /** 匹配所有 `<c ...>`：group1 = 属性串，group2 = 内容。兼容自闭合的空单元格。 */
    private val ALL_CELLS = Regex(
        """<c\s([^>]*?)(?:/>|>(.*?)</c>)""",
        RegexOption.DOT_MATCHES_ALL
    )
    private val ATTR_REF = Regex("""\br="([A-Z]+\d+)"""")
    private val ATTR_TYPE = Regex("""\bt="([^"]*)"""")

    private fun readDocumentXml(bytes: ByteArray): String? {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") return zip.readBytes().toString(Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        return null
    }

    // ---------------- 合并单元格展开 ----------------

    /**
     * 把一个表格的原始单元格铺平成矩形文本网格。
     *
     * 规则（与重写前一致）：
     * - 某列有悬垂的 rowspan 时，**先补该列**，再消费下一个原始单元格；
     * - `colspan` 的每一格都写同一份文本；
     * - `vMerge` 续行取上一行的同列文本，且不产生新的悬垂状态；
     * - 行尾把从当前列起**连续**的悬垂格补齐（不连续的不补，留给下一行）；
     * - 每行结束把悬垂计数减一，归零即移除。
     */
    private fun expand(rows: List<List<RawCell>>): List<List<String>> {
        val grid = ArrayList<MutableList<String>>()
        val carry = HashMap<Int, Carry>()

        for (row in rows) {
            val line = ArrayList<String>()
            var col = 0
            var taken = 0

            while (taken < row.size || carry.keys.any { it >= col }) {
                val pending = carry[col]
                if (pending != null) {
                    line.put(col, pending.text)
                    col++
                    continue
                }
                if (taken >= row.size) break

                val cell = row[taken]
                taken++

                if (cell.mergeContinue) {
                    line.put(col, grid.lastOrNull()?.getOrNull(col).orEmpty())
                    col += cell.colspan
                    continue
                }

                for (k in 0 until cell.colspan) {
                    line.put(col + k, cell.text)
                    if (cell.rowspan > 1) carry[col + k] = Carry(cell.text, cell.rowspan)
                }
                col += cell.colspan
            }

            // 行尾补齐连续的悬垂格
            var tail = col
            while (true) {
                val pending = carry[tail] ?: break
                line.put(tail, pending.text)
                tail++
            }

            for (k in carry.keys.toList()) {
                val c = carry[k] ?: continue
                val left = c.remaining - 1
                if (left <= 0) carry.remove(k) else carry[k] = c.copy(remaining = left)
            }
            grid.add(line)
        }
        return grid
    }

    /** 写第 idx 格，必要时把行补长（补的是空串）。 */
    private fun MutableList<String>.put(idx: Int, value: String) {
        while (size <= idx) add("")
        this[idx] = value
    }

    private fun attr(attrs: String, name: String): Int =
        Regex("$name\\s*=\\s*[\"']?(\\d+)", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 1

    private val DOT = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

    // ── 预先编译的正则 ──
    //
    // 下面这些都曾在「每格」循环体内现场构造：一份 docx 有几十到几百个 `w:tc`，
    // 每个格子都会重新编译 3 条正则（tcPr / gridSpan / w:t）。pattern 与 option
    // 都是常量，编译一次即可，行为完全一致。
    private val TABLE_RE = Regex("<w:tbl[ >].*?</w:tbl>", RegexOption.DOT_MATCHES_ALL)
    private val TC_PROPS_RE = Regex("<w:tcPr>.*?</w:tcPr>", RegexOption.DOT_MATCHES_ALL)
    private val GRID_SPAN_RE = Regex("<w:gridSpan[^>]*w:val=\"(\\d+)\"")
    private val W_T_RE = Regex("<w:t(?:\\s[^>]*)?>(.*?)</w:t>", RegexOption.DOT_MATCHES_ALL)
    /** xlsx 的文本节点是 `<t>`，与 docx 的 `<w:t>` 不同前缀，不能复用 [W_T_RE]。 */
    private val XLSX_T_RE = Regex("<t(?:\\s[^>]*)?>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)

    /** 返回每处匹配的捕获组列表（组 0 是整段匹配之外的第一个捕获组）。 */
    private fun findAll(pattern: String, input: String): List<List<String>> =
        Regex(pattern, DOT).findAll(input).map { m -> m.groupValues.drop(1) }.toList()

    private fun findAllDotted(pattern: String, input: String): List<String> =
        Regex(pattern, RegexOption.DOT_MATCHES_ALL).findAll(input).map { it.value }.toList()

    private fun clean(html: String): String =
        html.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .let(::unescapeXml)
            .trim()

    private fun unescapeXml(s: String): String = s
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
}
