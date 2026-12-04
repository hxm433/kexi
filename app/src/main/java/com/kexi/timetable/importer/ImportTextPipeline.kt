package com.kexi.timetable.importer

import android.content.Context
import com.kexi.timetable.data.repo.KexiRepository

import com.kexi.timetable.importer.parser.ChineseCsvParser
import com.kexi.timetable.importer.parser.CsvParser
import com.kexi.timetable.importer.parser.HtmlTableParser
import com.kexi.timetable.importer.parser.IcsParser
import com.kexi.timetable.importer.parser.SemanticListParser
import com.kexi.timetable.importer.parser.ShareTextParser
import com.kexi.timetable.importer.parser.TextParser
import com.kexi.timetable.importer.parser.WakeUpCsvParser
import com.kexi.timetable.importer.rule.RulePack
import com.kexi.timetable.importer.rule.RulePackRegistry

/**
 * 文本入口管线：正文 → 解析器链 → 草稿。
 *
 * 分发顺序固定为 HTML → ICS → 解析器链；顺序即行为（同一份文件会命中不同解析器），
 * 因此这里不做任何重排。
 */
internal class ImportTextPipeline(
    private val context: Context,
    private val repo: KexiRepository,
    private val builder: OcrScheduleBuilder
) {

    /**
     * 文本入口。
     *
     * [pack] 默认按正文表头关键词路由（[RulePackRegistry.detect]）：命中正方/强智等
     * 已知教务系统就带上它自己的字段标签/别名/节次写法，未命中回落 [RulePack.GENERAL]。
     * 直接粘贴文本的调用方无需传参，行为与默认包一致。
     */
    suspend fun parseTextContent(
        content: String,
        pack: RulePack = RulePackRegistry.detect(content)
    ): ParsedSchedule {
        if (content.isBlank()) error("内容为空")
        if (content.toByteArray().size > ImportRepository.MAX_BYTES) {
            error("文件过大（>${ImportRepository.MAX_BYTES / 1024}KB），请拆分后再导入")
        }
        val e = repo.loadEnv()

        // 1) HTML
        val trimmed = content.trimStart().removePrefix("\uFEFF")
        if (trimmed.startsWith("<") || content.contains("<table", ignoreCase = true)) {
            val r = HtmlTableParser(e.totalWeeks, e.maxSection, e.scheme, pack).parse(content)
            if (!r.isEmpty) return builder.finalize(r.copy(source = ImportRepository.SOURCE_HTML), e)
        }

        // 2) ICS
        if (content.contains("BEGIN:VCALENDAR", ignoreCase = true)) {
            val r = IcsParser(e.semesterStart, e.totalWeeks, e.scheme, e.maxSection).parse(content)
            if (r.isEmpty) error("ics 文件里没有可用事件（需含 DTSTART 与 SUMMARY）")
            return builder.finalize(r.copy(source = ImportRepository.SOURCE_ICS), e)
        }

        // 3) 解析器链
        for ((p, source) in parsers(e.totalWeeks, pack)) {
            if (p.canParse(content)) {
                val r = p.parse(content)
                if (r.isEmpty) error("文件格式正确但没有解析出任何课程，请检查内容")
                return builder.finalize(r.copy(source = source), e)
            }
        }

        error("无法识别的课表格式（支持：截图 / PDF / docx / HTML / CSV / 分享文本 / ics）")
    }

    /** 解析器注册表：顺序即行为，每个解析器自带落库来源。 */
    private fun parsers(totalWeeks: Int, pack: RulePack): List<Pair<TextParser, String>> = listOf(
        ShareTextParser(totalWeeks, pack) to ImportRepository.SOURCE_SHARE_TEXT,
        WakeUpCsvParser(totalWeeks, pack) to ImportRepository.SOURCE_WAKEUP_CSV,
        ChineseCsvParser(totalWeeks, pack) to ImportRepository.SOURCE_CSV,
        CsvParser(totalWeeks, pack) to ImportRepository.SOURCE_CSV,
        // 放在最后：前面几种都是有明确表头/分隔符的，语义文本靠关键字兜底
        SemanticListParser(totalWeeks, pack) to ImportRepository.SOURCE_SEMANTIC
    )
}