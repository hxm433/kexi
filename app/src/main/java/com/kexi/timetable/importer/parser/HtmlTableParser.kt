package com.kexi.timetable.importer.parser

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.DraftWarning
import com.kexi.timetable.importer.ParsedSchedule
import com.kexi.timetable.importer.rule.RulePack

/**
 * HTML 表格：本地 HTML 文件（课表页另存为 .html）走这里。
 *
 * 不引 jsoup —— 课表表格结构简单，正则足够，还省 300KB。
 * `colspan` / `rowspan` 展开后交给 [TableGridParser]。
 */
class HtmlTableParser(
    private val totalWeeks: Int = 25,
    private val maxSection: Int = 15,
    private val scheme: SectionScheme? = null,
    private val pack: RulePack = RulePack.GENERAL
) : TextParser {

    override fun canParse(content: String): Boolean {
        val head = content.trimStart().removePrefix("\uFEFF").take(2000)
        return head.startsWith("<") || content.contains("<table", ignoreCase = true)
    }

    override fun parse(content: String): ParsedSchedule {
        val grid = GridExtract.fromHtml(content)
        if (grid.isEmpty()) {
            return ParsedSchedule(warnings = listOf(DraftWarning(0, "HTML 里没有表格")))
        }
        return TableGridParser(totalWeeks, maxSection, scheme, pack).parse(grid)
    }
}
