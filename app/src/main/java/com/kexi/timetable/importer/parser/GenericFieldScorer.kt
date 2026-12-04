package com.kexi.timetable.importer.parser

import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.FieldScore
import com.kexi.timetable.importer.FieldSource
import com.kexi.timetable.importer.dayIndexOf

/**
 * **与来源格式无关**的字段打分器。
 *
 * 教科书里没有「这个值可信吗」这回事：教务系统的格式有几百种，任何按教师/教室
 * 固定标签写死的判定都只对一个供应商有效。这里换一个判据 —— **证据强度**，
 * 只看「这个值本身是怎么得到的、像不像该字段」，不看它来自哪种文件：
 *
 * | 等级 | 分 | 典型来源 |
 * |---|---|---|
 * | 显式标签 | 0.95 | `教师:张伟`、`教室:教三201` |
 * | 结构位置 | 0.90 | 由表头列定位、由行列对齐确定 |
 * | 正则语法 | 0.80 | `1-16周`、`(1-2节)`、`2-210` |
 * | 形态启发 | 0.65 | 看着像（2–4 个汉字当人名） |
 * | 推断/默认 | 0.50 | 没有信息，只能按整学期/行号兜底 |
 *
 * 0.65 仍在 [com.kexi.timetable.importer.CourseDraft] 的黄线 0.6 之上 ——
 * 这是刻意的：**「看着像」不该把本来明确的条目拉黄**，只有真正靠猜
 * （0.50）与取值冲突才交给人工复核。
 */
object GenericFieldScorer {

    /** 显式标签命中（如 `教师：`）—— 最强证据，格式无关地说「文件自己写明了字段名」。 */
    fun explicitLabel(): FieldScore = FieldScore(0.95f, FieldSource.RULE_TAG)

    /** 结构位置（列由表头定位、行由行列对齐）—— 强证据，位置关系本身就是定义。 */
    fun structural(): FieldScore = FieldScore(0.90f, FieldSource.RULE_TAG)

    /** 正则命中（节次/周次语法、教室编号写法）—— 中强证据，命中即合法形态。 */
    fun regexHit(): FieldScore = FieldScore(0.80f, FieldSource.HEURISTIC)

    /** 启发式（看着像）—— 弱证据，但不该降级整条草稿。 */
    fun heuristic(): FieldScore = FieldScore(0.65f, FieldSource.HEURISTIC)

    /** 推断/默认值 —— 最弱，进 HITL。 */
    fun inferred(): FieldScore = FieldScore(0.50f, FieldSource.INFERRED)

    /**
     * 「没有这条信息 → 按业内约定的默认值处理」（典型：未标周次 = 整学期）。
     *
     * 与 [inferred] 的区别在于：这里不是猜出来的值，而是教务导出里**本来就代表这个语义**
     * 的约定（[CsvParser] / [TableGridParser] 早已按同一取舍给 0.9）。
     * 若也按 0.5 处理，所有无周次的表格都会整体变黄，反而让真正的疑点被淹没。
     */
    fun defaulted(): FieldScore = FieldScore(0.90f, FieldSource.INFERRED)

    /**
     * 按「内容形态」给分：不依赖任何教务系统的固定标签，只看这个值本身像不像该字段。
     * 空值没有证据，一律 [inferred]。
     */
    fun fromText(raw: String, kind: DraftField): FieldScore {
        val t = raw.trim().trim('★', '☆', '○', '△', ' ', '\u3000')
        if (t.isEmpty()) return inferred()
        return when (kind) {
            DraftField.NAME -> nameScore(t)
            DraftField.TEACHER -> teacherScore(t)
            DraftField.ROOM -> roomScore(t)
            DraftField.DAY -> dayScore(t)
            DraftField.SECTIONS -> sectionScore(t)
            DraftField.WEEKS -> weekScore(t)
        }
    }

    // ───────────────────────── 各字段的形态判据 ─────────────────────────

    /**
     * 课名：2–30 字且不是纯数字 → `heuristic`；含课程词（学/论/实验…）→ `regexHit`。
     *
     * 纯数字（`1-16`、`08:00`）更可能是周次/时间被切出来的残片，不是课名，
     * 给 `inferred` 让用户看一眼 —— 这类残片一旦变成课名，课表上就会出现「2-210」这门课。
     */
    private fun nameScore(t: String): FieldScore = when {
        t.length !in 2..30 -> heuristic()
        PURE_NUMBER.matches(t) -> inferred()
        COURSE_WORDS.containsMatchIn(t) -> regexHit()
        else -> heuristic()
    }

    /**
     * 教师：带 `教师:`/`老师:` 前缀或结尾「老师/教授/讲师」→ 显式标签。
     *
     * 结尾职称是这篇数据自己声明的身份（`张老师`），强度等同标签；
     * 其余 2–4 个汉字无数字只算「像人名」，给启发式 —— 4 字以上或含数字的多半是课名/教室。
     */
    private fun teacherScore(t: String): FieldScore = when {
        TEACHER_LABEL.containsMatchIn(t) -> explicitLabel()
        TEACHER_TITLE.containsMatchIn(t) -> explicitLabel()
        HAN_2_TO_4.matches(t) && t.none { it.isDigit() } -> heuristic()
        else -> heuristic()
    }

    /**
     * 教室：含楼/室/机房/馆/场等场地词，或 `数字-数字` 编号（`2-210`）→ `regexHit`。
     *
     * 这两类写法覆盖了跨格式的绝大多数教室命名；都不命中时只能算「像」，
     * 但**不给低分** —— 教室是不是空的/怪名，交给 DraftValidator 的串位规则。
     */
    private fun roomScore(t: String): FieldScore = when {
        ROOM_WORDS.containsMatchIn(t) -> regexHit()
        NUMERIC_RANGE.containsMatchIn(t) -> regexHit()
        else -> heuristic()
    }

    /** 星期：模板里能识别的星期词就是显式声明（`周一`/`星期一`/`1`）→ 显式标签。 */
    private fun dayScore(t: String): FieldScore =
        if (dayIndexOf(t) != null) explicitLabel() else inferred()

    /** 节次：含「节」或 `数字区间` → 语法命中；裸节次号无标记，只能算启发式。 */
    private fun sectionScore(t: String): FieldScore = when {
        t.contains("节") -> regexHit()
        NUMERIC_RANGE.containsMatchIn(t) -> regexHit()
        else -> heuristic()
    }

    /** 周次：含「周」或数字/区间 → 语法命中；完全无数字的文本不是周次表达式。 */
    private fun weekScore(t: String): FieldScore = when {
        t.contains("周") -> regexHit()
        NUMERIC_RANGE.containsMatchIn(t) -> regexHit()
        t.any { it.isDigit() } -> regexHit()
        else -> heuristic()
    }

    // ───────────────────────── 词法常量 ─────────────────────────

    /** 纯数字/区间/时间串：`1-16`、`201`、`08:00-09:40`。 */
    private val PURE_NUMBER = Regex("^[\\d\\s.,\\-~—–:：/]+$")

    /** 数字区间：`1-2`、`1~16`、`2至4`。 */
    private val NUMERIC_RANGE = Regex("\\d{1,3}\\s*[-~—–至]\\s*\\d{1,3}")

    /** 课程特征字：命中基本可以断定这是课名而不是人名/地点。 */
    private val COURSE_WORDS = Regex(
        "课|学|论|实验|设计|分析|原理|概论|基础|技术|方法|训练|英语|数学|物理|化学|体育|政治|史|哲学|导论"
    )

    /** `教师:` / `老师：` / `任课教师:` 前缀。 */
    private val TEACHER_LABEL = Regex("(教师|老师|任课教师)\\s*[:：]")

    /** 结尾职称：`张老师` / `李教授`。 */
    private val TEACHER_TITLE = Regex("(老师|教授|讲师|助教)$")

    /** 2–4 个汉字（人名长度区间）。 */
    private val HAN_2_TO_4 = Regex("^[\\u4e00-\\u9fff]{2,4}$")

    /** 场地词。留 `教` 是为了兼容 `教三201`、`一教` 这类校内简称。 */
    private val ROOM_WORDS = Regex("楼|室|教|机房|实验|馆|场|厅|中心|校区")
}