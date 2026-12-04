package com.kexi.timetable.importer

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/*
 * 【测试专用 · 对照实现】原文逐字复制自
 *   app/src/main/java/com/kexi/timetable/importer/parser/GridExtract.kt
 * 仅把 object 名改为 LegacyGridExtract；逻辑一字未改，不得修改。
 */
object LegacyGridExtract {

    private data class RawCell(
        val text: String,
        val rowspan: Int = 1,
        val colspan: Int = 1,
        val mergeContinue: Boolean = false
    )

    // ---------------- HTML ----------------

    fun fromHtml(html: String): List<List<String>> {
        val tables = Regex("<table[^>]*>(.*?)</table>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(html).map { it.groupValues[1] }.toList()
        if (tables.isEmpty()) return emptyList()

        val parsed = tables.map { table ->
            Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .findAll(table).map { tr ->
                    Regex("<t[dh]([^>]*)>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .findAll(tr.groupValues[1])
                        .map { m ->
                            val attrs = m.groupValues[1]
                            RawCell(
                                text = clean(m.groupValues[2]),
                                rowspan = attr(attrs, "rowspan"),
                                colspan = attr(attrs, "colspan")
                            )
                        }.toList()
                }.toList()
        }
        // 取单元格最多的那张表（教务页面常带导航表格）
        val best = parsed.maxByOrNull { rows -> rows.sumOf { it.size } } ?: return emptyList()
        return expand(best)
    }

    // ---------------- DOCX ----------------

    /** 手写 OOXML：`w:tbl / w:tr / w:tc / w:gridSpan / w:vMerge`，不引第三方库。 */
    fun fromDocx(bytes: ByteArray): List<List<String>> {
        var xml: String? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    xml = zip.readBytes().toString(Charsets.UTF_8)
                    break
                }
                entry = zip.nextEntry
            }
        }
        val doc = xml ?: return emptyList()
        val tbl = Regex("<w:tbl[ >].*?</w:tbl>", RegexOption.DOT_MATCHES_ALL).find(doc)?.value ?: doc
        val rows = Regex("<w:tr[ >].*?</w:tr>", RegexOption.DOT_MATCHES_ALL).findAll(tbl).map { tr ->
            Regex("<w:tc[ >].*?</w:tc>", RegexOption.DOT_MATCHES_ALL).findAll(tr.value).map { tc ->
                val body = tc.value
                val pr = Regex("<w:tcPr>.*?</w:tcPr>", RegexOption.DOT_MATCHES_ALL).find(body)?.value.orEmpty()
                val span = Regex("<w:gridSpan[^>]*w:val=\"(\\d+)\"").find(pr)?.groupValues?.get(1)?.toIntOrNull() ?: 1
                val vMerge = pr.contains("<w:vMerge")
                val restart = pr.contains("w:val=\"restart\"")
                val text = Regex("<w:t(?:\\s[^>]*)?>(.*?)</w:t>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(body).joinToString("\n") { it.groupValues[1] }
                    .let { unescapeXml(it) }
                    .trim()
                RawCell(text = text, colspan = span, mergeContinue = vMerge && !restart)
            }.toList()
        }.toList()
        return expand(rows)
    }

    // ---------------- 合并单元格展开 ----------------

    private fun attr(attrs: String, name: String): Int =
        Regex("$name\\s*=\\s*[\"']?(\\d+)", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 1

    private fun expand(rows: List<List<RawCell>>): List<List<String>> {
        val grid = ArrayList<MutableList<String>>()
        val pending = HashMap<Int, Pair<String, Int>>() // col -> (text, 还要覆盖几行)

        for (row in rows) {
            val line = ArrayList<String>()
            var col = 0
            var i = 0
            while (i < row.size || pending.keys.any { it >= col }) {
                val p = pending[col]
                if (p != null) {
                    while (line.size <= col) line.add("")
                    line[col] = p.first
                    col++
                    continue
                }
                if (i >= row.size) break
                val c = row[i]
                i++
                if (c.mergeContinue) {
                    val above = grid.lastOrNull()?.getOrNull(col).orEmpty()
                    while (line.size <= col) line.add("")
                    line[col] = above
                    col += c.colspan
                    continue
                }
                for (k in 0 until c.colspan) {
                    while (line.size <= col + k) line.add("")
                    line[col + k] = c.text
                    if (c.rowspan > 1) pending[col + k] = c.text to c.rowspan
                }
                col += c.colspan
            }
            var extra = col
            while (true) {
                val p = pending[extra] ?: break
                while (line.size <= extra) line.add("")
                line[extra] = p.first
                extra++
            }
            val keys = pending.keys.toList()
            for (k in keys) {
                val cur = pending[k] ?: continue
                val left = cur.second - 1
                if (left <= 0) pending.remove(k) else pending[k] = cur.first to left
            }
            grid.add(line)
        }
        return grid
    }

    private fun clean(html: String): String =
        html.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .let { unescapeXml(it) }
            .trim()

    private fun unescapeXml(s: String): String = s
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
}
