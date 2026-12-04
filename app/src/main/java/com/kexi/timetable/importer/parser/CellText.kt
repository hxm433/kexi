package com.kexi.timetable.importer.parser

import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.FieldScore
import com.kexi.timetable.importer.FieldSource

import com.kexi.timetable.importer.rule.RulePack

/**
 * 一个格子里的**一门课的一个时段**（一格多课时会有多条）。
 *
 * @param range 格内自带节次标记时为非空；为空表示要靠行位置推断
 */
internal data class CellCourse(
    val name: String,
    val teacher: String = "",
    val room: String = "",
    val range: IntRange? = null,
    val weeks: List<Int>? = null,
    /** 每字段置信度（解析器冻结后不可变）。 */
    val fieldScores: Map<DraftField, FieldScore> = emptyMap()
) {
    /**
     * `fieldScores` **不参与相等性** —— 理由同 CourseDraft：
     * P2 等价对照测试（LegacyCellText）用整对象相等判定解析行为，新增旁路字段不能算进去。
     */
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CellCourse) return false
        return name == other.name &&
            teacher == other.teacher &&
            room == other.room &&
            range == other.range &&
            weeks == other.weeks
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + teacher.hashCode()
        result = 31 * result + room.hashCode()
        result = 31 * result + (range?.hashCode() ?: 0)
        result = 31 * result + (weeks?.hashCode() ?: 0)
        return result
    }
}

// ───────────────────────── 词法模式 ─────────────────────────
// 这些正则就是行为本身：改一个字符位，解析结果就变。重写时原样保留。
//
// ROOM_TAG / TEACHER_TAG 的标签字面量改为从 RulePack 取：默认包 == 历史字面量，
// 只把「差异」数据化，匹配语义（顺序、空白、冒号、截断字符类）一个字都没动。

// 节次正则直接取规则包的默认数据 —— 「默认值 == 旧实现」由同一份字符串保证，不靠人肉对照。
private val SECTION_RANGE = Regex(RulePack.DEFAULT_SECTION_PATTERNS[0])
private val SECTION_ONE = Regex(RulePack.DEFAULT_SECTION_PATTERNS[1])


private fun roomTagRegex(pack: RulePack) =
    Regex("(?:${pack.roomTags.joinToString("|")})\\s*[:：]\\s*([^/|\\n]+)")

private fun teacherTagRegex(pack: RulePack) =
    Regex("(?:${pack.teacherTags.joinToString("|")})\\s*[:：]\\s*([^/|\\n]+)")
private val PAREN_MARK = Regex("[（(][单双]?[)）]")
private val TOKEN_SPLIT = Regex("[\\s/|,，、]+")
private val NUMERIC_ONLY = Regex("^[\\d\\-~—–,，.]+$")
private val LATIN_ROOM = Regex("[A-Za-z]{1,3}\\d{2,4}")
private val LATIN_NAME = Regex("[A-Za-z][A-Za-z .]{1,19}")

/** 课程名特征字：出现这些字基本就是课名，不是人名。 */
// 注意别把常见姓氏/名字用字放进来：「郑军」的「军」曾经在这里，导致教师被当成课名
private const val COURSE_CHARS = "学论语理化程术育础史治策势创业设计实验分析法方概原图绘音乐美构型导训健读写作听练"

/** 被切碎的字段名：出现在课名位只会让校对页变成垃圾场。 */
private val META_TAGS = listOf(
    "场地:", "场地：", "教师:", "教师：", "教室:", "教室：", "校区:", "校区：",
    "教学班:", "教学班：", "教学班组成", "考核方式", "选课备注", "学分:", "学分：",
    "总学时", "周学时", "课程学时组成", "核方式"
)

/** 带标签的元数据行判定（只认这三种标签，其余标签走课名分支）。 */
private val TAGGED_META_MARKS = listOf("场地:", "场地：", "教师:", "教师：", "教室:", "教室：")

// ───────────────────────── 主流程 ─────────────────────────

/**
 * 单元格文本 → 若干门课。
 *
 * 真实教务格子的形态是「课名 / 教师 / 周次 / 教室」多行，而且**一格可能含多个时段**：
 *
 * ```
 * 高等数学(上)
 * 张伟          ← 1-6 周的老师
 * 1-6周
 * 教三201
 * 7-16周        ← 换老师换教室
 * 李娜
 * 教三305
 * ```
 *
 * 所以不能「按行切课」，要用状态机：**周次行 / 节次行是时段边界**，
 * 边界之后先认教室、再认人名，遇到「既不是教室也不是人名」的行才开启新课。
 *
 * 重写说明（P2-a）：状态从 5 个局部变量收进 [CellDraft]，四个判定分支拆成
 * [absorbBoundary] / [absorbTaggedMeta] / [absorbMeta] 三个函数。
 * **分支顺序、`flush` 的早退语义、token 判定优先级一律未改**——
 * 这些都由 `ParserEquivalenceTest` 用 4336 组输入逐字段对照。
 */
internal fun parseCellText(
    text: String,
    totalWeeks: Int,
    pack: RulePack = RulePack.GENERAL
): List<CellCourse> {
    val lines = text.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return emptyList()

    val draft = CellDraft(pack)
    for (line in lines) {
        val weeks = weeksOf(line, totalWeeks, pack)
        val range = sectionOf(line, pack)

        when {
            // 时段边界：含周次或节次
            weeks != null || range != null -> draft.absorbBoundary(line, weeks, range)
            TAGGED_META_MARKS.any { line.contains(it) } -> draft.absorbTaggedMeta(line)
            // 还没读到课名
            !draft.openedName -> draft.openName(line)
            else -> draft.absorbMeta(line)
        }
    }
    draft.close()
    return draft.courses
}

/**
 * 一个格子的解析状态。
 *
 * 字段语义与重写前的 5 个局部变量一一对应：`openedName` 就是原来的 `inMeta`
 * （"课名位已经被占过了"），不是"是否处在元数据区"。
 */
private class CellDraft(pack: RulePack) {
    private val roomTag = roomTagRegex(pack)
    private val teacherTag = teacherTagRegex(pack)
    private val weekRange = weekRangeRegex(pack)

    var name = ""
    var teacher = ""
    var room = ""
    var weeks: List<Int>? = null
    var range: IntRange? = null
    var openedName = false

    val courses = ArrayList<CellCourse>()

    /** 当前时段的逐字段打分；[close] 时冻结进 [CellCourse]。 */
    private val scores = LinkedHashMap<DraftField, FieldScore>()

    /** 同一字段多来源时保留分数更高的那个（标签命中应当压过启发式）。 */
    private fun mark(field: DraftField, score: Float, source: FieldSource) {
        val old = scores[field]
        if (old == null || score > old.score) scores[field] = FieldScore(score, source)
    }

    /**
     * 收一个时段。
     *
     * **早退很重要**：课名为空时直接返回，且不清空教师/教室/周次——
     * 这些值属于"还没成形的下一门课"，清了就丢字段。
     */
    fun close() {
        if (name.isBlank()) {
            scores.clear()
            return
        }
        val clean = name.trim('★', '☆', ' ', '　', ',', '，', '/', '-', '—')
        if (clean.isNotEmpty()) {
            // 单字课名在真实脏数据里多半是折行残片（「成」/「光学」），只给到黄线附近
            mark(DraftField.NAME, if (clean.length <= 1) 0.6f else 0.9f, FieldSource.HEURISTIC)
            courses += CellCourse(clean, teacher, room, range, weeks, scores.toMap())
        }
        // 同一门课可能还有下一段（换老师/换教室），课名保留，其余重置
        teacher = ""
        room = ""
        weeks = null
        range = null
        scores.clear()
    }

    fun openName(line: String) {
        name = stripSectionMarks(line)
        openedName = true
    }

    /** 分支 ①：这一行带周次或节次 —— 时段开始（也可能是上一个时段的收尾）。 */
    fun absorbBoundary(line: String, newWeeks: List<Int>?, newRange: IntRange?) {
        if (weeks != null || range != null) close()
        // 只带节次的行会把周次清掉：`weeks` 在这里读的是 close() 之后的值
        weeks = newWeeks ?: weeks
        range = newRange
        // 打分与赋值来源严格对应：只有真的从这一行读出来的才算「规则命中」
        if (newWeeks != null) mark(DraftField.WEEKS, 0.9f, FieldSource.RULE_TAG)
        if (newRange != null) mark(DraftField.SECTIONS, 0.95f, FieldSource.RULE_TAG)

        // 同一行可能还带标签字段：`(1-2节)1-16周/场地:2-217/教师:童怀水`
        roomTag.find(line)?.groupValues?.get(1)?.trim()?.let { if (room.isBlank()) { room = it; mark(DraftField.ROOM, 0.95f, FieldSource.RULE_TAG) } }
        teacherTag.find(line)?.groupValues?.get(1)?.trim()?.let { if (teacher.isBlank()) { teacher = it; mark(DraftField.TEACHER, 0.95f, FieldSource.RULE_TAG) } }

        // 也可能是一行里平铺多个字段：`1-8周 黄涛 教三101`
        // 甚至「周次在前」：`1-16周(单) 军事理论 郑军 文科楼201`
        val rest = line
            .replace(weekRange, " ")
            .replace(WEEK_PAREN_PARITY, " ")
            .replace(WEEK_PREFIX_PARITY, " ")
            .replace(SECTION_RANGE, " ")
            .replace(SECTION_ONE, " ")
            .replace(roomTag, " ")
            .replace(teacherTag, " ")
            .replace(PAREN_MARK, " ")

        // 一行里只定一次课名：
        //   `9-16周 化学实验 冯雪 化学楼B01`      → 化学实验（新课）
        //   `1-16周 创新创业基础 线上 腾讯会议`    → 创新创业基础（腾讯会议是教室，别抢课名）
        var nameTakenHere = false
        for (token in rest.split(TOKEN_SPLIT)) {
            val t = token.trim()
            if (t.length < 2 || t.all { c -> c.isDigit() || c in "()-—/" }) continue
            when {
                looksLikeRoom(t) && room.isBlank() -> { room = t; mark(DraftField.ROOM, 0.65f, FieldSource.HEURISTIC) }
                looksLikeTeacher(t) && teacher.isBlank() -> { teacher = t; mark(DraftField.TEACHER, 0.65f, FieldSource.HEURISTIC) }
                !nameTakenHere && t != name && !isMetaFragment(t) -> {
                    name = stripSectionMarks(t)
                    nameTakenHere = true
                }
            }
        }
        openedName = true
    }

    /** 分支 ②：`场地:xxx` / `教师:xxx` / `教室:xxx` 这种纯标签行。 */
    fun absorbTaggedMeta(line: String) {
        roomTag.find(line)?.groupValues?.get(1)?.trim()?.let { if (room.isBlank()) { room = it; mark(DraftField.ROOM, 0.95f, FieldSource.RULE_TAG) } }
        teacherTag.find(line)?.groupValues?.get(1)?.trim()?.let { if (teacher.isBlank()) { teacher = it; mark(DraftField.TEACHER, 0.95f, FieldSource.RULE_TAG) } }
        openedName = true
    }

    /** 分支 ③：课名之后的普通行 —— 教室 → 教师 → 新课名。 */
    fun absorbMeta(line: String) {
        // PDF 单元格很窄，教师名会被硬折成两行：「…教师:葛」+「璇/教学班:…」。
        // 只有上一行只取到单字时才拼，且下一行必须是「汉字串 + 字段分隔符」开头，
        // 正常的 2~3 字教师/课名行不会命中。
        if (teacher.length == 1) {
            val lead = line.takeWhile { it in '\u4e00'..'\u9fff' }
            if (lead.isNotEmpty() && lead.length <= 2 && lead.length < line.length &&
                line[lead.length] in "/| "
            ) {
                teacher += lead
                return
            }
        }
        if (looksLikeRoom(line) && room.isBlank()) {
            room = line
            mark(DraftField.ROOM, 0.65f, FieldSource.HEURISTIC)
            return
        }
        if (looksLikeTeacher(line) && teacher.isBlank()) {
            teacher = line
            mark(DraftField.TEACHER, 0.65f, FieldSource.HEURISTIC)
            return
        }
        // 还没读到「(1-2节)」「1-8周」这类时段标记时，下面的行**不另起一门**：
        // 真实课表里课名常被折成两行（「高级语言程序设计」+「（C）★」、
        // 「大学生职业发展与就业」+「指导（II）★」），照原样会把一门课劈成两半，
        // 前半截没有节次 → 整门课被丢掉。带星号/括号的续行直接并回课名。
        if (range == null && weeks == null && name.isNotBlank()) {
            // 只有当前 name 真的像个课名时才并/忽略（不含 : / 这类字段分隔符）。
            // 否则会把新课名粘到上一门课残留的元数据行上，
            // 变成「学班:电路分析-0004/教学班电磁学」这种名字，整门课作废。
            val nameLooksReal = name.none { it == ':' || it == '：' || it == '/' || it == ';' }
            if (nameLooksReal) {
                val continues = line.endsWith("★") || line.endsWith("☆") ||
                    line.startsWith("（") || line.startsWith("(")
                if (continues) {
                    // 当前只剩一个残字（比如上一行被切成「成」）时直接换成新名字，
                    // 否则会拼出「成光学」这种课名
                    name = if (name.length <= 1) line.trimEnd('★', '☆') else name + line.trimEnd('★', '☆')
                }
                // 其余都是课名被折行后的碎块（「班组成」「:2523…」），
                // 还没读到节次之前不另起一门
                openedName = true
                return
            }
        }
        close()
        name = stripSectionMarks(line)
        openedName = true
    }
}

// ───────────────────────── 标量判定 ─────────────────────────

private fun stripSectionMarks(text: String): String =
    text.replace(SECTION_RANGE, "").replace(SECTION_ONE, "").trim()

internal fun sectionOf(text: String, pack: RulePack = RulePack.GENERAL): IntRange? {
    sectionOfByPatterns(text, pack.sectionPatterns)?.let { return it }
    // 默认 patterns 就是原实现本身，未命中说明本行没有节次标记，不必再跑一遍
    if (pack.sectionPatterns == RulePack.DEFAULT_SECTION_PATTERNS) return null
    // 规则包未命中 → 回落原实现（自定义规则只能「加」，不能把旧写法弄丢）
    return sectionOfLegacy(text)
}

/** 按 pack.sectionPatterns 依次匹配：第 1 组 = 起始节，第 2 组（可缺）= 结束节。 */
private fun sectionOfByPatterns(text: String, patterns: List<String>): IntRange? {
    for (pattern in patterns) {
        val m = sectionRegex(pattern).find(text) ?: continue
        val from = m.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
        val to = m.groupValues.getOrNull(2)?.toIntOrNull() ?: from
        if (from in 1..30 && to in from..30) return from..to
    }
    return null
}

/** 旧 `sectionOf` 原样保留：规则包未命中时的兜底路径。 */
private fun sectionOfLegacy(text: String): IntRange? {
    SECTION_RANGE.find(text)?.let { m ->
        val from = m.groupValues[1].toIntOrNull() ?: return@let
        val to = m.groupValues[2].toIntOrNull() ?: return@let
        if (from in 1..30 && to in from..30) return from..to
    }
    SECTION_ONE.find(text)?.let { m ->
        val only = m.groupValues[1].toIntOrNull() ?: return@let
        if (only in 1..30) return only..only
    }
    return null
}

/**
 * 一行文本里的周次 → 周次列表。
 *
 * 语法解析全部收口在 [WeekExpr]；这里只把掩码适配成既有调用方使用的升序列表。
 */
internal fun weeksOf(
    text: String,
    totalWeeks: Int,
    pack: RulePack = RulePack.GENERAL
): List<Int>? = WeekExpr.find(text, totalWeeks, pack)?.weeks()


private val SECTION_REGEX_CACHE = java.util.concurrent.ConcurrentHashMap<String, Regex>()

private fun sectionRegex(pattern: String): Regex =
    SECTION_REGEX_CACHE.getOrPut(pattern) { Regex(pattern) }

/**
 * 元数据残片：`场地:2-217`、`/教师:童怀水`、`教学班组成` 这种被切碎的字段。
 * 它们不是课名，落进草稿只会让校对页变垃圾场。
 */
internal fun isMetaFragment(text: String): Boolean {
    val t = text.trim()
    if (t.isEmpty()) return true
    if (t.first() == '/' || t.first() == '=' || t.first() == '|') return true
    // 纯数字 / 数字区间（`1-16`、`201`）：OCR 把周次、教室号拆出来的残片
    if (NUMERIC_ONLY.matches(t)) return true
    return META_TAGS.any { t.contains(it) }
}

/** 教室：中文+数字（`教三201`）、含楼/馆/场/室、或 `A301` 这类字母+数字。 */
private fun looksLikeRoom(token: String): Boolean {
    val s = token.trim()
    if (s.length !in 2..20) return false
    if (s.any { it in '\u4e00'..'\u9fff' } && s.any { it.isDigit() }) return true
    if (s.contains("楼") || s.contains("馆") || s.contains("场") || s.contains("室")) return true
    return LATIN_ROOM.matches(s)
}

/**
 * 人名判定：2–3 个汉字、不含数字、不含课程特征字；或 2–20 位纯字母（外教）。
 *
 * 「大学物理」4 个字 → 不是人名；「热学」含「学」→ 不是人名。
 * 这两条是踩过的坑：早先按「最长的 token」猜课名，把「王兴豪」当成了课名。
 */
private fun looksLikeTeacher(token: String): Boolean {
    val s = token.trim()
    if (s.isEmpty()) return false
    if (LATIN_NAME.matches(s)) return true
    if (s.length !in 2..3) return false
    if (s.any { it.isDigit() }) return false
    if (s.any { it in COURSE_CHARS }) return false
    if (s.contains("楼") || s.contains("馆") || s.contains("场") || s.contains("室")) return false
    return s.all { it in '\u4e00'..'\u9fff' }
}
