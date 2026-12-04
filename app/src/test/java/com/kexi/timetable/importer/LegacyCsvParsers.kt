package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.TextParser
import com.kexi.timetable.importer.parser.sectionOf
import com.kexi.timetable.importer.parser.splitCsvRows

/*
 * 【测试专用 · 对照实现】原文逐字复制自（2026-11-17 行为等价重写 P2-b）：
 *   parser/CsvParser.kt        -> LegacyCsvParser
 *   parser/ChineseCsvParser.kt -> LegacyChineseCsvParser
 *   parser/WakeUpCsvParser.kt  -> LegacyWakeUpCsvParser
 * 仅改类名，逻辑一字未改。不得修改本文件。
 */

/**
 * 通用 CSV：英文表头。
 *
 * 必需列 `name, day, start, end, weeks`，可选 `teacher, room`：
 *
 * ```csv
 * name,teacher,room,day,start,end,weeks
 * 高等数学,周明,逸夫楼201,1,1,2,1-16
 * ```
 *
 * 周次列支持 `~` 区间。
 */
class LegacyCsvParser(private val totalWeeks: Int = 25) : TextParser {

    override fun canParse(content: String): Boolean {
        val lines = content.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.size < 2) return false
        val header = lines.first().lowercase()
        return REQUIRED_COLUMNS.all { header.contains(it) }
    }

    override fun parse(content: String): ParsedSchedule {
        val delimiter = when {
            content.lineSequence().firstOrNull()?.contains('\t') == true -> '\t'
            content.lineSequence().firstOrNull()?.contains(';') == true -> ';'
            else -> ','
        }
        val rows = splitCsvRows(content, delimiter)
        if (rows.size < 2) return ParsedSchedule()

        val header = rows.first().map { it.trim().lowercase() }
        fun col(name: String): Int? = header.indexOf(name).takeIf { it >= 0 }

        val cName = col("name") ?: return ParsedSchedule()
        val cDay = col("day") ?: return ParsedSchedule()
        val cStart = col("start") ?: return ParsedSchedule()
        val cEnd = col("end")
        val cWeeks = col("weeks")
        val cTeacher = col("teacher")
        val cRoom = col("room")

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        rows.drop(1).forEachIndexed { i, cells ->
            val lineNo = i + 2
            val name = cells.getOrNull(cName)?.trim().orEmpty()
            if (name.isEmpty()) return@forEachIndexed

            val day = dayIndexOf(cells.getOrNull(cDay).orEmpty())
            val start = cells.getOrNull(cStart)?.trim()?.toIntOrNull()
            if (day == null || start == null) {
                warnings += DraftWarning(lineNo, "「$name」day/start 无法解析，已跳过")
                return@forEachIndexed
            }
            val end = cEnd?.let { cells.getOrNull(it)?.trim()?.toIntOrNull() } ?: start
            val weeks = cWeeks?.let { parseWeeks(cells.getOrNull(it).orEmpty(), totalWeeks) }
                ?: (1..totalWeeks).toList()

            drafts += CourseDraft(
                name = name,
                teacher = cTeacher?.let { cells.getOrNull(it)?.trim() }.orEmpty(),
                room = cRoom?.let { cells.getOrNull(it)?.trim() }.orEmpty(),
                dayOfWeek = day,
                startSection = start,
                endSection = end.coerceAtLeast(start),
                weeks = weeks
            )
        }
        return ParsedSchedule(drafts, warnings)
    }

    private companion object {
        val REQUIRED_COLUMNS = listOf("name", "day", "start", "end", "weeks")
    }
}

/**
 * 中文表头的通用 CSV。
 *
 * 教务系统和各类课表 App 导出的 CSV 表头五花八门，但字段就那几个：
 *
 * ```csv
 * 星期,课程名称,节次,教师,学分,周次,上课地点
 * 课程名称;星期;节次;老师;地点;周数
 * 课程,星期,节次
 * ```
 *
 * 关键差异是「节次」可能合并成一列（`1-2` / `第3-4节`），也可能是
 * 「开始节数 + 结束节数」两列 —— 两种都吃。
 *
 * 它在解析器链里排在 [WakeUpCsvParser] 之后：[WakeUpCsvParser] 专治
 * 「课程名称 + 开始节数」这种严格表头，剩下的中文表头都归这里。
 */
class LegacyChineseCsvParser(private val totalWeeks: Int = 25) : TextParser {

    override fun canParse(content: String): Boolean {
        val head = content.lineSequence().firstOrNull { it.isNotBlank() } ?: return false
        if (!head.contains("星期") && !head.contains("周几")) return false
        return NAME_COLS.any { head.contains(it) }
    }

    override fun parse(content: String): ParsedSchedule {
        val head = content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val delimiter = when {
            head.contains(';') -> ';'
            head.contains('；') -> '；'
            head.contains('\t') -> '\t'
            else -> ','
        }
        val rows = splitCsvRows(content, delimiter)
        if (rows.size < 2) return ParsedSchedule()

        val header = rows.first().map { it.trim() }
        fun col(vararg names: String): Int? {
            for (n in names) {
                val i = header.indexOfFirst { it == n }
                if (i >= 0) return i
            }
            // 退一步：包含关系（「上课地点」包含「地点」）
            for (n in names) {
                val i = header.indexOfFirst { it.contains(n) && it.length <= n.length + 4 }
                if (i >= 0) return i
            }
            return null
        }

        val cName = col(*NAME_COLS) ?: return ParsedSchedule()
        val cDay = col("星期", "周几", "星期几") ?: return ParsedSchedule()
        val cSection = col("节次", "节数", "节")
        val cStart = col("开始节数", "开始节", "起始节")
        val cEnd = col("结束节数", "结束节", "终止节")
        val cTeacher = col("老师", "教师", "任课教师")
        val cRoom = col("地点", "教室", "上课地点", "上课教室")
        val cWeeks = col("周数", "周次", "上课周")

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        rows.drop(1).forEachIndexed { i, cells ->
            val lineNo = i + 2
            val name = cells.getOrNull(cName)?.trim().orEmpty()
            if (name.isEmpty()) return@forEachIndexed

            val day = dayIndexOf(cells.getOrNull(cDay).orEmpty())
            if (day == null) {
                warnings += DraftWarning(lineNo, "「$name」星期无法解析，已跳过")
                return@forEachIndexed
            }

            val range = cSection?.let { parseSection(cells.getOrNull(it).orEmpty()) }
                ?: run {
                    val s = cStart?.let { cells.getOrNull(it)?.trim()?.toIntOrNull() }
                    val e = cEnd?.let { cells.getOrNull(it)?.trim()?.toIntOrNull() }
                    if (s != null) s..(e ?: s) else null
                }
            if (range == null) {
                warnings += DraftWarning(lineNo, "「$name」节次无法解析，已跳过")
                return@forEachIndexed
            }

            val weeksRaw = cWeeks?.let { cells.getOrNull(it)?.trim() }.orEmpty()
            val weeks = parseWeeks(weeksRaw, totalWeeks)
            drafts += CourseDraft(
                name = name,
                teacher = cTeacher?.let { cells.getOrNull(it)?.trim() }.orEmpty(),
                room = cRoom?.let { cells.getOrNull(it)?.trim() }.orEmpty(),
                dayOfWeek = day,
                startSection = range.first,
                endSection = range.last,
                weeks = weeks ?: (1..totalWeeks).toList(),
                issues = if (weeksRaw.isNotBlank() && weeks == null) {
                    listOf("周次「$weeksRaw」无法解析，已按全部周处理")
                } else emptyList()
            )
        }
        return ParsedSchedule(drafts, warnings)
    }

    private fun parseSection(raw: String): IntRange? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        sectionOf(s)?.let { return it }
        Regex("(\\d{1,2})\\s*[-~—–至]\\s*(\\d{1,2})").find(s)?.let { m ->
            val a = m.groupValues[1].toIntOrNull() ?: return@let
            val b = m.groupValues[2].toIntOrNull() ?: return@let
            if (a in 1..20 && b in a..20) return a..b
        }
        s.toIntOrNull()?.let { if (it in 1..20) return it..it }
        return null
    }

    private companion object {
        val NAME_COLS = arrayOf("课程名称", "课程名", "课程", "名称", "科目")
    }
}

/**
 * 兼容 WakeUp课程表 的 CSV 导出。
 *
 * 识别条件：内容同时含「课程名称」与「开始节数」。
 * 分隔符按表头嗅探（和 WakeUp 原版一致）：`课程名称;星期` → `;`，`课程名称\t星期` → `\t`，默认 `,`。
 *
 * 中文 Excel 导出的 CSV 默认是 GBK，编码在 [com.kexi.timetable.importer.ImportRepository.decodeText] 里处理。
 */
class LegacyWakeUpCsvParser(private val totalWeeks: Int = 25) : TextParser {

    override fun canParse(content: String): Boolean =
        content.contains("课程名称") && content.contains("开始节数")

    override fun parse(content: String): ParsedSchedule {
        val head = content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val delimiter = when {
            head.contains(';') -> ';'
            head.contains('；') -> '；'
            head.contains('\t') -> '\t'
            else -> ','
        }
        val rows = splitCsvRows(content, delimiter)
        if (rows.isEmpty()) return ParsedSchedule()

        val header = rows.first().map { it.trim() }
        val idx = header.withIndex().associate { (i, h) -> h to i }
        fun col(vararg names: String): Int? = names.firstNotNullOfOrNull { idx[it] }

        val cName = col("课程名称", "课程名", "名称")
        val cDay = col("星期", "星期几", "周几")
        val cStart = col("开始节数", "开始节")
        val cEnd = col("结束节数", "结束节")
        val cTeacher = col("老师", "教师", "任课教师")
        val cRoom = col("地点", "教室", "上课地点")
        val cWeeks = col("周数", "周次", "上课周")

        if (cName == null || cDay == null || cStart == null) {
            return ParsedSchedule(
                warnings = listOf(DraftWarning(1, "表头缺少必要列（课程名称/星期/开始节数）"))
            )
        }

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        rows.drop(1).forEachIndexed { i, cells ->
            val lineNo = i + 2
            val name = cells.getOrNull(cName)?.trim().orEmpty()
            if (name.isEmpty()) return@forEachIndexed

            val day = dayIndexOf(cells.getOrNull(cDay).orEmpty())
            val start = cells.getOrNull(cStart)?.trim()?.toIntOrNull()
            if (day == null || start == null) {
                warnings += DraftWarning(lineNo, "「$name」星期/开始节数无法解析，已跳过")
                return@forEachIndexed
            }
            val end = cEnd?.let { cells.getOrNull(it)?.trim()?.toIntOrNull() } ?: start
            val weeksRaw = cWeeks?.let { cells.getOrNull(it)?.trim() }.orEmpty()
            val weeks = parseWeeks(weeksRaw, totalWeeks) ?: (1..totalWeeks).toList()

            drafts += CourseDraft(
                name = name,
                teacher = cTeacher?.let { cells.getOrNull(it)?.trim() }.orEmpty(),
                room = cRoom?.let { cells.getOrNull(it)?.trim() }.orEmpty(),
                dayOfWeek = day,
                startSection = start,
                endSection = end.coerceAtLeast(start),
                weeks = weeks,
                issues = if (weeksRaw.isNotEmpty() && parseWeeks(weeksRaw, totalWeeks) == null) {
                    listOf("周次「$weeksRaw」无法解析，已按全部周处理")
                } else emptyList()
            )
        }
        return ParsedSchedule(drafts, warnings)
    }
}
