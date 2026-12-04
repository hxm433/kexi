package com.kexi.timetable.importer.parser

import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.dayIndexOf
import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.DraftWarning
import com.kexi.timetable.importer.FieldScore
import com.kexi.timetable.importer.ParsedSchedule

import com.kexi.timetable.importer.rule.RulePack

/**
 * 语义文本：从教务系统网页 / 学校 App 里直接复制出来的课表。
 *
 * 两种常见形态都能读：
 *
 * ```
 * 高等数学（AII）
 * 周一 第1-2节 1-16周 教三201 童怀水
 * ```
 *
 * ```
 * 高等数学
 * (1-2节)1-16周/校区:抚州本部/场地:2-217/教师:童怀水
 * 周一
 * ```
 *
 * 和 [ShareTextParser]（`|` 分隔）不同，这里没有固定列：靠「周一 / 第1-2节 / 1-16周」
 * 这些**语义标记**定位，再按块归属课名、教室、教师。块之间用空行、分隔线或
 * 「上一条已经完整（有星期+节次）后又出现纯课名行」来切。
 *
 * 重写说明（P2-e）：分块逻辑抽成 [BlockSplitter]（含三种边界），块内解析收成 [readBlock]。
 * **行为细节原样保留**：`星期` 与 `节次` 必须各出现至少一次才认这个解析器；
 * 节次区间必须 `start ≥ 1` 且 `end ≥ start`（超出本类不设上界，由下游 DraftValidator 按 maxSection 裁剪）；
 * 课名取「星期标记之前、最后一段像名字的中文」；教室/教师优先取带标签的字段，再退回残片启发式。
 */
class SemanticListParser(
    private val totalWeeks: Int = 25,
    private val pack: RulePack = RulePack.GENERAL
) : TextParser {

    override fun canParse(content: String): Boolean {
        // 至少要有「星期」和「节次」两类语义标记，否则交给别的解析器
        val days = DAY.findAll(content).count()
        val sections = SECTION_RANGE.findAll(content).count() + SECTION_ONE.findAll(content).count()
        return days >= 1 && sections >= 1
    }

    override fun parse(content: String): ParsedSchedule {
        val drafts = ArrayList<CourseDraft>()
        var skipped = 0

        for (block in BlockSplitter.split(content)) {
            val draft = readBlock(block.joinToString("\n"))
            if (draft == null) {
                skipped++
                continue
            }
            drafts += draft
        }

        val warnings = if (skipped > 0) {
            listOf(DraftWarning(0, "有 $skipped 段文字缺少星期或节次，已跳过"))
        } else emptyList()

        return ParsedSchedule(drafts, warnings)
    }

    // ---------------- 单个块 ----------------

    private fun readBlock(text: String): CourseDraft? {
        val dayMatch = DAY.find(text) ?: return null
        val sectionMatch = SECTION_RANGE.find(text) ?: SECTION_ONE.find(text) ?: return null
        val day = dayIndexOf(dayMatch.value, pack) ?: return null

        // RANGE 有 2 个捕获组（=3 项含整段），ONE 只有 1 个（=2 项）
        val hasRange = sectionMatch.groups.size >= 3 && sectionMatch.groups[2] != null
        val rangeStart = sectionMatch.groupValues[1].toIntOrNull() ?: return null
        val rangeEnd = if (hasRange) {
            sectionMatch.groupValues[2].toIntOrNull() ?: return null
        } else {
            rangeStart
        }
        if (rangeStart < 1 || rangeEnd < rangeStart) return null

        val weeksMatch = matchWeeks(text)
        val weeksMask = weeksMatch?.let {
            WeekExpr.parse(it.expr + it.parity, totalWeeks, pack)
        }
        val weeks = weeksMask?.weeks() ?: (1..totalWeeks).toList()

        val name = extractName(text.substring(0, dayMatch.range.first))
        if (name.isNullOrBlank()) return null

        val residuals by lazy { residualTokens(text, dayMatch, sectionMatch, weeksMatch) }
        val room = taggedRoom(text)
            ?: residuals.firstOrNull { ROOMISH.matches(it) && !TEACHERISH.matches(it) }
                .orEmpty()
        val teacher = taggedTeacher(text)
            ?: residuals.lastOrNull { TEACHERISH.matches(it) }
                .orEmpty()

        // 星期/节次由语义标记（`周一`、`第1-2节`）直接声明 → 强证据；
        // 周次只有「解析成表达式」才算语法命中；未标时按整学期默认值处理（常规语义，不拉黄条）。
        // 课名/教师/教室在本解析器里没有固定列，只能按值形态判定，故走 fromText；
        // 带 `教师:`/`场地:` 标签的取值会被 fromText 升到显式标签。
        val scores = LinkedHashMap<DraftField, FieldScore>()
        scores[DraftField.DAY] = GenericFieldScorer.explicitLabel()
        scores[DraftField.SECTIONS] = GenericFieldScorer.regexHit()
        scores[DraftField.WEEKS] = when {
            weeksMask != null -> GenericFieldScorer.regexHit()
            // 写了周次却解析不出来 = 真实疑点；完全没写 = 整学期默认值（常规语义）
            weeksMatch != null -> GenericFieldScorer.inferred()
            else -> GenericFieldScorer.defaulted()
        }
        scores[DraftField.NAME] = GenericFieldScorer.fromText(name, DraftField.NAME)
        if (room.isNotEmpty()) {
            scores[DraftField.ROOM] = GenericFieldScorer.fromText(room, DraftField.ROOM)
        }
        if (teacher.isNotEmpty()) {
            scores[DraftField.TEACHER] = GenericFieldScorer.fromText(teacher, DraftField.TEACHER)
        }

        return CourseDraft(
            name = name,
            teacher = teacher,
            room = room,
            dayOfWeek = day,
            startSection = rangeStart,
            endSection = rangeEnd,
            weeks = weeks,
            fieldScores = scores
        )
    }

    private fun taggedRoom(text: String): String? =
        ROOM_FIELD.find(text)?.groupValues?.get(1)?.trim()

    private fun taggedTeacher(text: String): String? =
        TEACHER_FIELD.find(text)?.groupValues?.get(1)?.trim()

    /** 周次标记命中结果：`whole` 用于从残片里剔除，`expr` + `parity` 交给 [WeekExpr.parse]。 */
    private data class WeeksMatch(val expr: String, val parity: String, val whole: String)

    /**
     * 既有「1-16周(单)」优先；未命中再试无「周」字括号标记 `1-16(单)` 与
     * `单周1-16` / `双周 3-16` 前缀写法。fallback 表达式必须含区间或列表。
     */
    private fun matchWeeks(text: String): WeeksMatch? {
        WEEKS.find(text)?.let { m ->
            return WeeksMatch(m.groupValues[1], m.groupValues.getOrElse(2) { "" }, m.value)
        }
        WEEK_PAREN_PARITY.findAll(text).firstOrNull { hasWeekSpanOrList(it.groupValues[1]) }?.let { m ->
            return WeeksMatch(m.groupValues[1], m.groupValues[2], m.value)
        }
        WEEK_PREFIX_PARITY.findAll(text).firstOrNull { hasWeekSpanOrList(it.groupValues[2]) }?.let { m ->
            return WeeksMatch(m.groupValues[2], m.groupValues[1], m.value)
        }
        return null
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
        weeksMatch: WeeksMatch?
    ): List<String> {
        var rest = text
        weeksMatch?.let { rest = rest.replace(it.whole, " ") }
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
     *  3. 当前块已经「星期 + 节次」齐全，又出现一行纯课名 / 或一条完整记录。
     */
    private object BlockSplitter {

        fun split(content: String): List<List<String>> {
            val blocks = ArrayList<List<String>>()
            var current = ArrayList<String>()

            fun flush() {
                if (current.isNotEmpty()) {
                    blocks += current
                    current = ArrayList()
                }
            }

            for (raw in content.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || SEPARATOR.matches(line)) {
                    flush()
                    continue
                }
                if (line.startsWith("我的课表") || line.endsWith("课表")) {
                    flush()
                    continue
                }

                val hasDay = DAY.containsMatchIn(line)
                val hasSection = SECTION_RANGE.containsMatchIn(line) || SECTION_ONE.containsMatchIn(line)
                val complete = current.any { DAY.containsMatchIn(it) } &&
                    current.any { SECTION_RANGE.containsMatchIn(it) || SECTION_ONE.containsMatchIn(it) }

                // 上一条已经完整，又遇到一行「本身就是完整记录」（星期 + 节次同一行）：
                // 常见于 `大学英语(II) 周二 3-4节 4-15周 ...` 这种一行一条的复制格式
                // 或者遇到一行纯课名（OCR 风格：课名单独一行，下一行才是时间）
                if (complete && hasDay && hasSection) {
                    flush()
                } else if (complete && !hasDay && !hasSection && looksLikeName(line)) {
                    flush()
                }
                current += line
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
}
