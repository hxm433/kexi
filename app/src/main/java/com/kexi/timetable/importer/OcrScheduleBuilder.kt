package com.kexi.timetable.importer

import android.content.Context
import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.domain.schedule.OverlapRules
import com.kexi.timetable.domain.schedule.WeekSpan
import com.kexi.timetable.importer.parser.CellCourse
import com.kexi.timetable.importer.parser.DraftValidator
import com.kexi.timetable.importer.parser.OcrBlock
import com.kexi.timetable.importer.parser.OcrTableParser
import com.kexi.timetable.importer.parser.TableGridParser
import com.kexi.timetable.importer.parser.columnTexts
import com.kexi.timetable.importer.parser.dayCells
import com.kexi.timetable.importer.parser.parseCellText

/**
 * OCR / 文字块 → 草稿。
 *
 * 一条识别结果可能同时有两种结构解释（行 × 列网格、按星期列切格），
 * 这里负责把两条路都跑出来、按质量取优，并完成校验与默认勾选。
 * 与落库完全解耦：本类不碰 repo 的写接口。
 */
internal class OcrScheduleBuilder(
    private val context: Context,
    private val repo: KexiRepository
) {

    /**
     * 文字层「结构崩了」的判定。
     *
     * 真实案例：一份教务 PDF 的字体没有 ToUnicode，PDFBox 抽出来只有字、坐标全串，
     * 38 门课被塞进「周五 10-10 节」同一格 —— 数量看着不少，但完全不能用。
     * 判据两条：所有课挤在同一格 / 互相重叠的课超过一半。
     */
    fun structureBroken(drafts: List<CourseDraft>): Boolean {
        if (drafts.isEmpty()) return true
        if (drafts.size < 4) return false
        val cells = drafts.map { it.dayOfWeek to it.startSection }.distinct()
        if (cells.size == 1) return true
        return overlapPairs(drafts) * 2 >= drafts.size
    }

    /**
     * 解析质量打分。
     *
     * 只按「绿的多少」打分是错的：结构崩掉的网格解析会产出 68 条、其中 12 条绿，
     * 反而压过正确的 12 条。真正该罚的是**互相重叠**（一份课表不可能同一格两门课）
     * 和红色条数，所以冲突对要重罚。
     */
    fun quality(drafts: List<CourseDraft>): Int =
        drafts.count { it.confidence == Confidence.GREEN } * 3 +
            drafts.count { it.confidence == Confidence.YELLOW } -
            drafts.count { it.confidence == Confidence.RED } * 5 -
            overlapPairs(drafts) * 8

    /**
     * 课名可信度。
     *
     * 合并单元格里除了课名还有「14:00」「校区:抚州本部」「场地:2-210」这些行，
     * 解析器会把它们当成一门课 —— 结果课表上出现「08:00」这种课名。
     * 这里按形态筛掉：纯时间/数字、带字段分隔符、以字段名开头的都不是课名。
     */
    fun plausibleName(raw: String): Boolean {
        val t = raw.trim()
        if (t.length < 2) return false
        if (t.count { it.isDigit() } * 2 >= t.length) return false
        if (t.contains(':') || t.contains('：')) return false
        val junkPrefix = listOf(
            "校区", "场地", "教室", "地点", "教师", "老师", "教学班", "考核", "选课",
            "课程学时", "周学时", "总学时", "学分", "打印", "备注", "时间"
        )
        if (junkPrefix.any { t.startsWith(it) }) return false
        return t.any { it in '\u4e00'..'\u9fff' }
    }

    fun overlapPairs(drafts: List<CourseDraft>): Int =
        OverlapRules.overlapPairCount(drafts.map { it.asSpan() })

    /**
     * 按列切格 → 草稿。合并单元格（一格 2 节、7-8 行文字）的教务 PDF 只有这条能读对。
     * 节次优先用格子里自带的「(1-2节)」；没有就跳过该格并提示，不瞎猜。
     */
    fun draftsFromColumnCells(
        blocks: List<OcrBlock>,
        totalWeeks: Int,
        maxSection: Int,
        warn: (String) -> Unit = {}
    ): List<CourseDraft> {
        val cells = runCatching { dayCells(blocks) }.getOrDefault(emptyList())
        if (cells.isEmpty()) return emptyList()
        val out = ArrayList<CourseDraft>()
        var skipped = 0

        fun add(day: Int, c: CellCourse, top: Int = 0, bottom: Int = 0) {
            if (!plausibleName(c.name)) return
            // 没有节次标记就不猜：试过用左侧「节次号」的 y 反推，
            // OCR 把节次号读错时会生成「第 12 节」这种假课，比少一条更糟。
            val range = c.range ?: run { skipped += 1; return }
            val weeks = c.weeks?.filter { it in 1..totalWeeks }?.ifEmpty { null }
                ?: (1..totalWeeks).toList()
            val d = CourseDraft(
                name = c.name,
                teacher = c.teacher,
                room = c.room,
                dayOfWeek = day.coerceIn(1, 7),
                startSection = range.first.coerceIn(1, maxSection),
                endSection = range.last.coerceIn(range.first.coerceIn(1, maxSection), maxSection),
                weeks = weeks,
                // 按列切格路线也要带字段分：CellText 已按来源打好分，这里补「星期由表头列定位」
                fieldScores = c.fieldScores + mapOf(
                    DraftField.DAY to FieldScore(0.95f, FieldSource.RULE_TAG)
                )
            )
            // 两条路线会重复命中同一条草稿；但「同一格不同周次」（单周/双周各一条）是两回事，
            // 去重必须把周次也带上，否则单双周会被合成一条。
            val dup = out.any {
                it.name == d.name && it.dayOfWeek == d.dayOfWeek &&
                    it.startSection == d.startSection && it.weeks == d.weeks
            }
            if (!dup) out += d
        }
        for (cell in cells) {
            val parsed = parseCellText(cell.text, totalWeeks)
            for (c in parsed) add(cell.day, c, cell.top, cell.bottom)
        }

        // 兜底：切格是按「课名行」断的，课名若被上一格吞掉整门课就丢了。
        // 再把每一列的**整列文本**过一遍语义解析，把漏掉的课补回来（add 内部按
        // 课名+星期+起始节去重，不会重复）。
        for ((day, text) in columnTexts(blocks)) {
            for (c in parseCellText(text, totalWeeks)) add(day, c)
        }
        if (skipped > 0) {
            // 别静默丢：让校对页明确告诉用户「还有 N 条没读出来」
            warn("有 $skipped 条内容没有节次标记，已跳过；请对照原图补录")
        }
        return out
    }

    fun ocrToSchedule(
        blocks: List<OcrBlock>,
        warnings: MutableList<String>,
        source: String,
        e: Env
    ): ParsedSchedule {
        if (blocks.isEmpty()) {
            error(if (source == ImportRepository.SOURCE_PDF) "PDF 里既没有文字层也识别不出文字" else "图片里没识别出文字")
        }

        // 路线 A：行 × 列网格重建
        var gridParsed: ParsedSchedule? = null
        val grid = OcrTableParser().toGrid(blocks)
        if (grid.isNotEmpty()) {
            gridParsed = runCatching {
                TableGridParser(e.totalWeeks, e.maxSection, e.scheme).parse(grid)
            }.getOrNull()
        }

        // 路线 B：按星期列切格（合并单元格的课表 PDF 必须走这条）
        val cellDrafts = draftsFromColumnCells(blocks, e.totalWeeks, e.maxSection) { warnings += it }
        val cellParsed = if (cellDrafts.isEmpty()) null else ParsedSchedule(
            drafts = cellDrafts, source = source, warnings = emptyList()
        )

        val best = when {
            gridParsed == null && cellParsed == null ->
                error("识别出 ${blocks.size} 块文字，但拼不出表格结构（可能不是课表截图，或拍摄角度太斜）")
            gridParsed == null -> cellParsed
            cellParsed == null -> gridParsed
            quality(cellDrafts) > quality(gridParsed.drafts) -> cellParsed
            else -> gridParsed
        }!!
        val withWarn = best.copy(warnings = best.warnings + warnings.map { DraftWarning(0, it) })
        if (withWarn.isEmpty) error("表格结构识别出来了，但没有解析出课程")
        return finalize(withWarn.copy(source = source), e)
    }

    /**
     * 校验 + 默认勾选。
     *
     * [e] 由入口一路传进来，不再在这里重新 `env()`。
     * 原来 `parseFileBytes` → `ocrToSchedule` → `finalize` 各调一次 `env()`，
     * 同一次导入要做三轮「查学期 / 查课表 / 查节次 / 建课程词典」，
     * 而且三轮之间状态若有变化（用户刚好切了课表），校验用的还会是另一套参数。
     */
    fun finalize(raw: ParsedSchedule, e: Env): ParsedSchedule {
        val validator = DraftValidator(e.totalWeeks, e.maxSection, e.dictionary)
        val validated = validator.validate(raw.drafts)
        // 把「越界被跳过」的条目也带给校对页：不能静默少课
        val warns = raw.warnings + validator.droppedWarnings.map { DraftWarning(0, it) }
        return raw.copy(drafts = validated, warnings = warns).withDefaultSelection()
    }
}
private fun CourseDraft.asSpan(): WeekSpan =
    WeekSpan(dayOfWeek, startSection, endSection, mask)