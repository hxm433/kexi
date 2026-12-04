package com.kexi.timetable.importer

import com.kexi.timetable.domain.time.WeekDayNames
import com.kexi.timetable.domain.time.WeekMask
import com.kexi.timetable.importer.parser.WeekExpr
import com.kexi.timetable.importer.rule.RulePack

/**
 * 置信度。
 *
 * 这是整套导入的设计核心：**尽量解析出来，但绝不假装解析对了**。
 * 不确定的条目降级成黄条，默认不勾选，交给校对页确认。
 */
enum class Confidence {
    /** 解析明确，校对页默认勾选 */
    GREEN,

    /** 有疑点（推断出来的节次、可疑字段），默认不勾选 */
    YELLOW,

    /** 无法解析（课名为空），需人工补填 */
    RED
}

/** 导入草稿里可单独评分的字段。 */
enum class DraftField { NAME, TEACHER, ROOM, DAY, SECTIONS, WEEKS }

/** 字段分来源，便于校对页解释「为什么这条是黄的」。 */
enum class FieldSource { RULE_TAG, HEURISTIC, INFERRED, OCR }

/** 单个字段的置信度。 */
data class FieldScore(
    val score: Float,
    val source: FieldSource = FieldSource.HEURISTIC,
    val note: String = ""
)

/**
 * 一条解析产物 = **一个时段**。
 *
 * 注意这是「下一节」的模型：一条草稿只有一个星期 + 一段节次 + 一组周次。
 * 同一门课的多个时段是多条草稿，落库时按课名合并（教师/教室差异落到 slot 覆盖上）。
 */
data class CourseDraft(
    val name: String,
    val teacher: String = "",
    val room: String = "",
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val weeks: List<Int>,
    val confidence: Confidence = Confidence.GREEN,
    val issues: List<String> = emptyList(),
    val selected: Boolean = false,
    /** 每字段置信度；空 map = 该解析器未接入，视作不降级。 */
    val fieldScores: Map<DraftField, FieldScore> = emptyMap()
) {
    /** 落库用的周次掩码（内部用 Long，支持到 63 周）。 */
    val mask: WeekMask get() = WeekMask.of(*weeks.toIntArray())

    /**
     * 由字段分推导置信度；判定规则与 `DraftScoring.fromScores` 同源。
     */
    fun deriveConfidence(): Confidence = DraftScoring.fromScores(name, fieldScores)

    /**
     * `fieldScores` **不参与相等性**。
     *
     * 它是新增的旁路信息；既有解析等价测试（P2-a…P2-f）用整对象相等判定「重写前后行为一致」，
     * 若把它算进 equals，任何接入字段分的解析器都会与旧实现「不等」，等价回归全部失效。
     */
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CourseDraft) return false
        return name == other.name &&
            teacher == other.teacher &&
            room == other.room &&
            dayOfWeek == other.dayOfWeek &&
            startSection == other.startSection &&
            endSection == other.endSection &&
            weeks == other.weeks &&
            confidence == other.confidence &&
            issues == other.issues &&
            selected == other.selected
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + teacher.hashCode()
        result = 31 * result + room.hashCode()
        result = 31 * result + dayOfWeek
        result = 31 * result + startSection
        result = 31 * result + endSection
        result = 31 * result + weeks.hashCode()
        result = 31 * result + confidence.hashCode()
        result = 31 * result + issues.hashCode()
        result = 31 * result + selected.hashCode()
        return result
    }

    /** 显示用周次：「1-16」「1-16单」。 */
    val weeksText: String get() = mask.display()

    /** 校对页的一行副标题：`周一 1-2 节 · 1-16 周`。 */
    val slotText: String
        get() = "周${dayName(dayOfWeek)} ${startSection}-${endSection} 节 · ${weeksText} 周"
}

data class ParsedSchedule(
    val drafts: List<CourseDraft> = emptyList(),
    val warnings: List<DraftWarning> = emptyList(),
    /** 来源标识（CSV_WAKEUP / OCR_IMG / PDF …），落库时写进导入批次。 */
    val source: String = ""
) {
    val isEmpty: Boolean get() = drafts.isEmpty()
    val greenCount: Int get() = drafts.count { it.confidence == Confidence.GREEN }
    val yellowCount: Int get() = drafts.count { it.confidence == Confidence.YELLOW }
    val redCount: Int get() = drafts.count { it.confidence == Confidence.RED }

    /** 默认勾选规则：**只有绿条默认勾**。黄红要用户自己看。 */
    fun withDefaultSelection(): ParsedSchedule =
        copy(drafts = drafts.map { it.copy(selected = it.confidence == Confidence.GREEN) })

    fun toggle(index: Int): ParsedSchedule = copy(
        drafts = drafts.mapIndexed { i, d -> if (i == index) d.copy(selected = !d.selected) else d }
    )

    fun selectAll(value: Boolean): ParsedSchedule =
        copy(drafts = drafts.map { it.copy(selected = value) })

    /** 取消勾选指定下标（校对页的「跳过冲突项」）。 */
    fun deselect(indices: Set<Int>): ParsedSchedule =
        if (indices.isEmpty()) this
        else copy(drafts = drafts.mapIndexed { i, d ->
            if (i in indices) d.copy(selected = false) else d
        })

    /** 只留存疑项（校对页的「只看存疑」）。 */
    fun doubts(): List<Int> = drafts.indices.filter { drafts[it].confidence != Confidence.GREEN }
}

/** 带行号的警告 —— 用户能直接定位到第几行。 */
data class DraftWarning(val index: Int, val message: String) {
    override fun toString(): String = if (index > 0) "第 $index 行：$message" else message
}

/**
 * 星期单字名。
 *
 * 这里原来又存了一份 `listOf("一"…"日")` —— 是 R2 收口时**漏掉的第 9 份拷贝**
 * （当时把 `"一二三四五六日"` 与 `listOf("周一"…)` 都收敛了，唯独这份拆成单字的没动）。
 * 现在统一走 [WeekDayNames]，越界兜底也一致（返回 `?`）。
 */
fun dayName(day: Int): String = WeekDayNames.single(day)

/**
 * 星期词 → 1..7。
 *
 * 支持 `一 二 三 四 五 六 日 天` 和 `1..7`，以及 `周一 / 星期一 / 礼拜一` 这类前缀。
 */
fun dayIndexOf(text: String): Int? = dayIndexOf(text, RulePack.GENERAL)

/**
 * 规则包版：**先查 [RulePack.dayAliases]，未命中再走原有实现**。
 *
 * 别名匹配用「整串相等」或「以别名结尾」（取最长命中），而不是 `contains`：
 * 所有内置别名的末字都在 `一二三四五六日天` 之内，因此对任意输入，
 * 别名判定的结果与旧实现「只看最后一个字」逐字等价（golden 依赖这一点）。
 * `contains` 会把 `星期五楼` 这种非星期词误判成 5，故不使用。
 */
fun dayIndexOf(text: String, pack: RulePack): Int? {
    val t = text.trim()
    if (t.isEmpty()) return null

    dayFromAliases(t, pack)?.let { return it }

    // ↓ 原有实现原样保留：规则包未命中时兜底（含 `1..7` 与单字写法）
    val last = t.last()
    if (last.isDigit()) {
        val n = last - '0'
        return if (n in 1..7) n else null
    }
    return when (last) {
        '一' -> 1; '二' -> 2; '三' -> 3; '四' -> 4
        '五' -> 5; '六' -> 6; '日', '天' -> 7
        else -> null
    }
}

/** 别名命中：先精确，再按「末字相同」过滤后的最长后缀匹配。 */
private fun dayFromAliases(t: String, pack: RulePack): Int? {
    if (pack.dayAliases.isEmpty()) return null
    pack.dayAliases[t]?.let { return it }

    val lastChar = t.last()
    var best: String? = null
    for (key in pack.dayAliases.keys) {
        if (key.isEmpty() || key.last() != lastChar || !t.endsWith(key)) continue
        if (best == null || key.length > best.length) best = key
    }
    return best?.let { pack.dayAliases[it] }
}

/**
 * 周次表达式 → 周次列表。
 *
 * 支持 `1-16`、`1~16`、`1-16单`、`1,3,5`、`1-8,10-16`、`1、3、5`、`第1-16周`、`全周`。
 * 解析不出来返回 null（由调用方决定降级还是按默认周次处理）。
 */
fun parseWeeks(
    raw: String,
    totalWeeks: Int = 25,
    pack: RulePack = RulePack.GENERAL
): List<Int>? = WeekExpr.parse(raw, totalWeeks, pack)?.weeks()
