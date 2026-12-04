package com.kexi.timetable.importer.parser

/**
 * CSV 词法切分：支持引号包裹、`""` 转义、引号内换行。
 *
 * 行为约定（与重写前逐字等价，见 `ParserEquivalenceTest`）：
 * - 分隔符只在**引号外**生效；引号内的逗号是内容
 * - `""`（引号内连续两个）代表一个字面量 `"`，不关闭引号
 * - 引号**不**进入结果；字段两端空白被裁掉（含引号字段）
 * - 未闭合引号不报错，按内容原样收尾（教务导出经常截断）
 *
 * 实现是一个手写扫描器而不是正则：需要记住「是否在引号内」这一位状态，
 * 正则要么慢要么在未闭合时回溯爆炸。
 */
internal fun splitCsvLine(line: String, delimiter: Char): List<String> {
    val fields = ArrayList<String>()
    var field = StringBuilder()
    var quoted = false
    var i = 0

    while (i < line.length) {
        val c = line[i]
        if (c == '"') {
            i += when {
                !quoted -> { quoted = true; 1 }                          // 开引号
                i + 1 < line.length && line[i + 1] == '"' -> {           // 转义引号
                    field.append('"'); 2
                }
                else -> { quoted = false; 1 }                            // 闭引号
            }
            continue
        }
        if (c == delimiter && !quoted) {
            fields += field.toString().trim()
            field = StringBuilder()
            i++
            continue
        }
        field.append(c)
        i++
    }
    fields += field.toString().trim()
    return fields
}

/**
 * 按行切分，引号内的换行不算行尾。
 *
 * 与 [splitCsvLine] 的配合方式：本函数只负责「找出真正的行」，并把引号原样
 * 带下去（`splitCsvLine` 依赖它判断引号状态），字段切分与去空白仍在后者做。
 * 全空行被丢弃（教务 CSV 常在末尾留空行）。
 */
internal fun splitCsvRows(text: String, delimiter: Char): List<List<String>> {
    val rows = ArrayList<List<String>>()
    val line = StringBuilder()
    var quoted = false

    fun flush() {
        if (line.isNotBlank()) rows += splitCsvLine(line.toString(), delimiter)
        line.setLength(0)
    }

    for (c in text) {
        when {
            c == '"' -> { quoted = !quoted; line.append(c) }
            (c == '\n' || c == '\r') && !quoted -> flush()
            else -> line.append(c)
        }
    }
    flush()
    return rows
}
