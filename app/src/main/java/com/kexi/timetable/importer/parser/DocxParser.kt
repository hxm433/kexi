package com.kexi.timetable.importer.parser

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.DraftWarning
import com.kexi.timetable.importer.ParsedSchedule

/**
 * DOCX 表格：手写 OOXML 解析（`w:tbl / w:tr / w:tc / w:gridSpan / w:vMerge`）。
 *
 * 输出同样交给 [TableGridParser] —— HTML / docx / OCR 三条输入共用一套网格解析。
 */
class DocxParser(
    private val totalWeeks: Int = 25,
    private val maxSection: Int = 15,
    private val scheme: SectionScheme? = null
) {

    fun parse(bytes: ByteArray): ParsedSchedule {
        val grid = GridExtract.fromDocx(bytes)
        if (grid.isEmpty()) {
            return ParsedSchedule(warnings = listOf(DraftWarning(0, "docx 里没有表格")))
        }
        return TableGridParser(totalWeeks, maxSection, scheme).parse(grid)
    }
}
