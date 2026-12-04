package com.kexi.timetable.core.log

/**
 * 会话快照的编解码：把事件列表写成可读文本，再解析回来。
 *
 * ## 为什么用文本而不是 JSON / 序列化
 *
 * - 文本能直接人眼读，崩溃后即使解析失败，用户也还能看懂里面有什么；
 * - 不引入序列化依赖，也不涉及「反序列化不可信数据」的安全面；
 * - 解析可以做成**逐行宽松**：任何一行格式不认识就跳过，绝不整份失败。
 *
 * 最后一条最重要：这份文件的唯一用途是「帮人定位问题」，
 * 它自己解析失败时应该退化成「少几条事件」，而不是让应用启动报错。
 *
 * ## 格式
 *
 * ```
 * #KEXI-DIAG-SESSION v1
 * 1700000000000\tINFO\tMainViewModel\t数据形态 学期=1 课程=0\t附加细节
 * ```
 *
 * 用 TAB 分隔：事件文本里几乎不会出现 TAB，比逗号/竖线更安全
 * （课程名里可能有逗号，细节里可能有 `|`）。
 */
object DiagSessionCodec {

    private const val HEADER = "#KEXI-DIAG-SESSION v1"
    private const val SEP = '\t'
    private const val MAX_FIELD = 4000

    fun encode(entries: List<DiagLog.Entry>): String = buildString {
        appendLine(HEADER)
        entries.forEach { e ->
            append(e.at).append(SEP)
            append(e.level.name).append(SEP)
            append(e.tag.replace(SEP, ' ')).append(SEP)
            append(e.message.replace(SEP, ' ').replace('\n', ' '))
            if (!e.detail.isNullOrBlank()) {
                append(SEP)
                append(e.detail.replace(SEP, ' ').replace('\n', ' '))
            }
            appendLine()
        }
    }

    /**
     * 解析。**永不抛异常**，无法识别的行直接丢弃。
     *
     * @return 解析出的事件（旧 → 新）。空文件、格式不符、全损坏都返回空列表。
     */
    fun parse(text: String): List<DiagLog.Entry> {
        if (text.isBlank()) return emptyList()
        val lines = text.lineSequence().toList()
        // 必须是**完整头部**（含版本号），不能只校验前缀。
        // 只 startsWith 的话，将来升到 v2 时旧代码会把 v2 文件当 v1 解析，
        // 字段顺序一变就读出垃圾 —— 宁可整份拒绝。
        if (lines.isEmpty() || lines[0].trim() != HEADER) return emptyList()
        val out = ArrayList<DiagLog.Entry>()
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val parts = line.split(SEP)
            if (parts.size < 4) continue
            val at = parts[0].toLongOrNull() ?: continue
            val level = runCatching { DiagLog.Level.valueOf(parts[1]) }.getOrNull() ?: continue
            val tag = parts[2].take(MAX_FIELD)
            val msg = parts[3].take(MAX_FIELD)
            val detail = parts.getOrNull(4)?.take(MAX_FIELD)?.takeIf { it.isNotBlank() }
            out += DiagLog.Entry(at, level, tag, msg, detail)
        }
        return out
    }
}