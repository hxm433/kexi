package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.TextParser
import com.kexi.timetable.importer.parseWeeks
import com.kexi.timetable.importer.dayIndexOf

/*
 * 【测试专用 · 对照实现】原文逐字复制自（P2-e，2026-11-17）：
 *   parser/ShareTextParser.kt    -> LegacyShareTextParser
 *   parser/SemanticListParser.kt -> LegacySemanticListParser
 * 仅改类名，逻辑一字未改。不得修改本文件。
 */

class LegacyShareTextParser(private val totalWeeks: Int = 25) : TextParser {

    override fun canParse(content: String): Boolean {
        // 以前要求「前 3 个非空行全部合规」，一条坏行就把整份文件拒掉。
        // 现在按比例判断：多数行是竖线分隔就按分享文本处理，坏行在 parse 里跳过并给警告。
        val lines = content.lineSequence().filter { it.isNotBlank() }.take(10).toList()
        if (lines.isEmpty()) return false
        val structured = lines.count { line -> line.count { it == '|' } + 1 >= 6 }
        return structured >= 2 && structured * 2 >= lines.size ||
            (lines.size == 1 && structured == 1)
    }

    override fun parse(content: String): ParsedSchedule {
        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        content.lineSequence().forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEachIndexed
            val cells = line.split('|').map { it.trim() }
            if (cells.size < 6) {
                warnings += DraftWarning(i + 1, "字段数不足（${cells.size}/7），已跳过")
                return@forEachIndexed
            }

            val name = cells[0]
            if (name.isEmpty()) {
                warnings += DraftWarning(i + 1, "课名为空，已跳过")
                return@forEachIndexed
            }
            val day = cells[3].toIntOrNull()
            val start = cells[4].toIntOrNull()
            val end = cells.getOrNull(5)?.toIntOrNull() ?: start
            if (day == null || start == null || day !in 1..7) {
                warnings += DraftWarning(i + 1, "星期/节次无法解析，已跳过")
                return@forEachIndexed
            }

            val weeks = cells.getOrNull(6)?.let { parseWeeks(it, totalWeeks) }
                ?: (1..totalWeeks).toList()

            drafts += CourseDraft(
                name = name,
                teacher = cells.getOrNull(1).orEmpty(),
                room = cells.getOrNull(2).orEmpty(),
                dayOfWeek = day,
                startSection = start,
                endSection = (end ?: start).coerceAtLeast(start),
                weeks = weeks
            )
        }
        return ParsedSchedule(drafts, warnings)
    }
}

class LegacySemanticListParser(private val totalWeeks: Int = 25) : TextParser {

    private companion object {
        val DAY = Regex("(?:周|星期)\\s*([一二三四五六日天1-7])")
        val SECTION_RANGE = Regex("第?\\s*(\\d{1,2})\\s*[-~—–至]\\s*(\\d{1,2})\\s*节")
        val SECTION_ONE = Regex("第\\s*(\\d{1,2})\\s*节")
        val WEEKS = Regex("(\\d{1,2}\\s*[-~—–至]\\s*\\d{1,2}|[\\d,，、]+)\\s*周\\s*[（(]?\\s*(单|双)?\\s*[)）]?")
        val ROOM_FIELD = Regex("(?:场地|地点|教室|上课地点)\\s*[:：]\\s*([^\\s/]+)")
        val TEACHER_FIELD = Regex("(?:教师|老师|任课教师)\\s*[:：]\\s*([^\\s/]+)")
        val SEPARATOR = Regex("^[=\\-—_·*]{3,}$")
        val ROOMISH = Regex(".*(楼|教|室|馆|场|厅|中心|\\d+-\\d+).*")
        val TEACHERISH = Regex("^[\\u4e00-\\u9fff·]{2,4}$")
    }

    override fun canParse(content: String): Boolean {
        // 至少要有「星期」和「节次」两类语义标记，否则交给别的解析器
        val days = DAY.findAll(content).count()
        val sections = SECTION_RANGE.findAll(content).count() + SECTION_ONE.findAll(content).count()
        return days >= 1 && sections >= 1
    }

    override fun parse(content: String): ParsedSchedule {
        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()
        var skipped = 0

        for (block in splitBlocks(content)) {
            val text = block.joinToString("\n")
            val draft = parseBlock(text)
            if (draft == null) {
                skipped++
                continue
            }
            drafts += draft
        }
        if (skipped > 0) {
            warnings += DraftWarning(0, "有 $skipped 段文字缺少星期或节次，已跳过")
        }
        return ParsedSchedule(drafts, warnings)
    }

    private fun parseBlock(text: String): CourseDraft? {
        val dayMatch = DAY.find(text) ?: return null
        val sectionMatch = SECTION_RANGE.find(text) ?: SECTION_ONE.find(text) ?: return null
        val day = dayIndexOf(dayMatch.value) ?: return null

        val rangeStart: Int
        val rangeEnd: Int
        if (sectionMatch.groups.size >= 3 && sectionMatch.groups[2] != null) {
            rangeStart = sectionMatch.groupValues[1].toIntOrNull() ?: return null
            rangeEnd = sectionMatch.groupValues[2].toIntOrNull() ?: return null
        } else {
            rangeStart = sectionMatch.groupValues[1].toIntOrNull() ?: return null
            rangeEnd = rangeStart
        }
        if (rangeStart < 1 || rangeEnd < rangeStart) return null

        val weeksMatch = WEEKS.find(text)
        val weeks = weeksMatch?.let {
            parseWeeks(it.groupValues[1] + it.groupValues.getOrElse(2) { "" }, totalWeeks)
        } ?: (1..totalWeeks).toList()

        val name = extractName(text.substring(0, dayMatch.range.first))
        if (name.isNullOrBlank()) return null

        val room = ROOM_FIELD.find(text)?.groupValues?.get(1)?.trim()
            ?: residualTokens(text, dayMatch, sectionMatch, weeksMatch)
                .firstOrNull { ROOMISH.matches(it) && !TEACHERISH.matches(it) }
            .orEmpty()

        val teacher = TEACHER_FIELD.find(text)?.groupValues?.get(1)?.trim()
            ?: residualTokens(text, dayMatch, sectionMatch, weeksMatch)
                .lastOrNull { TEACHERISH.matches(it) }
            .orEmpty()

        return CourseDraft(
            name = name,
            teacher = teacher,
            room = room,
            dayOfWeek = day,
            startSection = rangeStart,
            endSection = rangeEnd,
            weeks = weeks
        )
    }

    /** 课名 = 星期标记之前、最后一段「像名字」的文字。 */
    private fun extractName(head: String): String? =
        head.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { it.startsWith("(") || it.startsWith("（") || it.startsWith("第") }
            .filterNot { it.contains('：') || it.contains(':') || it.contains("周") }
            .filterNot { it.any { c -> c in '0'..'9' } && it.length <= 4 }
            .lastOrNull { it.any { c -> c in '\u4e00'..'\u9fff' } }
            ?.trim()
            ?.takeIf { it.length >= 2 }

    /** 去掉星期 / 节次 / 周次后剩下的碎片，用来兜底找教室与教师。 */
    private fun residualTokens(
        text: String,
        dayMatch: MatchResult,
        sectionMatch: MatchResult,
        weeksMatch: MatchResult?
    ): List<String> {
        var rest = text
        weeksMatch?.let { rest = rest.replace(it.value, " ") }
        rest = rest.replace(sectionMatch.value, " ")
        rest = rest.replace(dayMatch.value, " ")
        return rest.split('\n', ' ', '/', '，', ',', '、')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { it.contains(':') || it.contains('：') }
            .filterNot { it.contains("校区") || it.contains("周") || it.contains("节") }
    }

    /**
     * 切块。三种边界：
     *  1. 空行 / 分隔线（`====`、`----`）；
     *  2. 标题行（「我的课表」「XXX 课表」）；
     *  3. 当前块已经「星期 + 节次」齐全，又出现一行纯课名。
     */
    private fun splitBlocks(content: String): List<List<String>> {
        val blocks = ArrayList<List<String>>()
        var cur = ArrayList<String>()

        fun flush() {
            if (cur.isNotEmpty()) {
                blocks += cur
                cur = ArrayList()
            }
        }

        for (raw in content.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || SEPARATOR.matches(line)) {
                flush(); continue
            }
            if (line.startsWith("我的课表") || line.endsWith("课表")) {
                flush(); continue
            }
            val hasDay = DAY.containsMatchIn(line)
            val hasSection = SECTION_RANGE.containsMatchIn(line) || SECTION_ONE.containsMatchIn(line)
            val complete = cur.any { DAY.containsMatchIn(it) } &&
                cur.any { SECTION_RANGE.containsMatchIn(it) || SECTION_ONE.containsMatchIn(it) }
            // 上一条已经完整，又遇到一行「本身就是完整记录」（星期 + 节次同一行）：
            // 常见于 `大学英语(II) 周二 3-4节 4-15周 ...` 这种一行一条的复制格式
            if (complete && hasDay && hasSection) flush()
            // 或者遇到一行纯课名（OCR 风格：课名单独一行，下一行才是时间）
            else if (complete && !hasDay && !hasSection && looksLikeName(line)) flush()
            cur += line
        }
        flush()
        return blocks
    }

    private fun looksLikeName(line: String): Boolean =
        line.any { it in '\u4e00'..'\u9fff' } &&
            !line.startsWith("(") && !line.startsWith("（") &&
            !line.contains('：') && !line.contains(':') &&
            !line.contains("周") && !line.contains("节")
}
