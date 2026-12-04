package com.kexi.timetable.importer.parser

import com.kexi.timetable.domain.schedule.OverlapRules
import com.kexi.timetable.domain.schedule.WeekSpan
import com.kexi.timetable.importer.Confidence
import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.DraftScoring

/**
 * 校验 + 置信度 + 词典纠错。
 *
 * 八条规则，全部来自真实脏数据的经验：
 *
 * | # | 规则 | 触发 | 输出 |
 * |---|---|---|---|
 * | 1 | 课名词典纠错 | 与已有课名 Levenshtein 距离在阈值内 | 纠正 |
 * | 2 | 节次越界 | 不在 1..maxSection | 裁剪（起点越界/倒置则丢弃） |
 * | 3 | 周次为空 | weeks 为空 | 按全部周 |
 * | 4 | 周次越界 | 任一周 > totalWeeks | 裁剪 |
 * | 5 | 周次不规则 | 间隔突变（1,2,3,5,7） | 提示数字可能误读 |
 * | 6 | 字段串位 | 教室含「教师/校区/教学班」 | 提示 |
 * | 7 | 课名缺失 | 课名为空 | 置「(待补课名)」→ RED |
 * | 8 | 时间重叠 | 同天节次相交 | 点名是哪门课 → RED |
 *
 * 规则 5 和 6 是真正的经验沉淀：数字误读和列错位是表格/OCR 最常见的两类错误。
 *
 * 重写说明（P2-f）：单条校验拆成 [applyNameRules] / [applySectionRules] /
 * [applyWeekRules] / [applyRoomRule] 四个步骤，各自返回「草稿 + 新增疑点」；
 * 重叠检测抽成 [findOverlaps]。**规则顺序、每条 issue 的文案、RED/YELLOW 的判定
 * 一律未改**——顺序变了，同一份脏数据会给出不同的疑点列表。
 */
class DraftValidator(
    private val totalWeeks: Int = 25,
    private val maxSection: Int = 15,
    private val dictionary: List<String> = emptyList()
) {

    /** 这次校验里被丢弃的条目（越界到无法定位），由调用方拼进导入告警。 */
    private val dropped = ArrayList<String>()
    val droppedWarnings: List<String> get() = dropped

    fun validate(drafts: List<CourseDraft>): List<CourseDraft> {
        dropped.clear()

        // 先逐条校验；越界到无法落位的直接丢弃（validateOne 返回 null）
        val perEntry = drafts.mapNotNull { validateOne(it) }
            // 同一门课同一天同节次同周次的重复行只留一条：
            // 表格合并单元格、重复渲染很常见，重复导入会让课表出现两份一样的课
            .distinctBy { with(it) { "${name}|${dayOfWeek}|${startSection}|${endSection}|${mask.bits}" } }

        // 再查跨条重叠
        return applyOverlap(perEntry)
    }

    // ---------------- 单条 ----------------

    private fun validateOne(input: CourseDraft): CourseDraft? {
        val issues = ArrayList<String>()

        // 1) 课名词典纠错 + 7) 课名缺失
        val named = applyNameRules(input, issues) ?: return null
        // 占位名分支直接返回：原实现就**不合并**调用方已有的 issues，
        // 只保留本函数算出来的（含「课名未识别」那条）
        if (named.name == PLACEHOLDER_NAME) return named

        // 2) 节次越界
        val sectioned = applySectionRules(named, issues) ?: return null

        // 3) 周次为空 + 4) 周次越界 + 5) 周次不规则
        val weeked = applyWeekRules(sectioned, issues)

        // 6) 教室字段串位
        applyRoomRule(weeked, issues)

        val all = (input.issues + issues).distinct()
        val base = if (all.isEmpty()) Confidence.GREEN else Confidence.YELLOW
        return weeked.copy(
            issues = all,
            // 字段级置信度只做「细化/降级」，不能把既有规则判定的绿条变黄：
            // 解析器约定「如果能标出是推断/启发式的，说明它本来就该由字段分解释」；
            // 反过来，既有 issues 或推断结论也不允许被字段分洗白。两者取更差的那个。
            confidence = DraftScoring.combine(base, weeked.name, weeked.fieldScores)
        )
    }

    /**
     * 规则 1 + 7：先纠错，再判缺失。
     *
     * 顺序不能反：先判缺失的话，`高等数` 这种半截名字永远不会被词典救回来。
     * 课名缺失时把 issues **整体替换**为「本轮算出来的 + 缺失提示」，
     * 不再合并传入草稿自带的 issues —— 这是重写前的既有语义。
     */
    private fun applyNameRules(draft: CourseDraft, issues: MutableList<String>): CourseDraft? {
        var d = draft

        if (d.name.isNotBlank() && dictionary.isNotEmpty()) {
            val fixed = correctName(d.name)
            if (fixed != null && fixed != d.name) {
                issues += "课名已按词典纠正：${d.name} → $fixed"
                d = d.copy(name = fixed)
            }
        }

        if (d.name.isBlank()) {
            issues += MISSING_NAME
            return d.copy(
                name = PLACEHOLDER_NAME,
                issues = issues.distinct(),
                confidence = Confidence.RED,
                selected = false
            )
        }
        return d
    }

    /**
     * 规则 2：节次越界。
     *
     * 起点就超出表体、或起止倒置：这条数据没法定位到格子上，**直接丢弃**（返回 null）。
     * 以前是裁剪成 12-12 —— 等于凭空造一门「第 12 节」的课，用户会以为课表错了。
     * 只有「尾部超界」才裁剪。
     */
    private fun applySectionRules(draft: CourseDraft, issues: MutableList<String>): CourseDraft? {
        val start = draft.startSection
        val end = draft.endSection

        if (start < 1 || start > maxSection || end < start) {
            dropped += "「${draft.name}」节次 $start-$end 超出范围(1-$maxSection)，已跳过"
            return null
        }

        if (end <= maxSection) return draft

        val newEnd = end.coerceAtMost(maxSection)
        issues += "节次 $start-$end 超出合理范围(1-$maxSection)，已调整为 $start-$newEnd"
        return draft.copy(endSection = newEnd)
    }

    /** 规则 3 + 4 + 5：周次为空 / 越界 / 不规则。 */
    private fun applyWeekRules(draft: CourseDraft, issues: MutableList<String>): CourseDraft {
        var weeks = draft.weeks

        if (weeks.isEmpty()) {
            issues += "周次为空，已按全部 $totalWeeks 周处理"
            weeks = allWeeks()
        }

        val over = weeks.filter { it > totalWeeks || it < 1 }
        if (over.isNotEmpty()) {
            issues += "周次 ${over.joinToString(",")} 超出范围(1-$totalWeeks)，已裁剪"
            weeks = weeks.filter { it in 1..totalWeeks }
            if (weeks.isEmpty()) weeks = allWeeks()
        }

        if (weeks.size >= 4 && irregular(weeks)) {
            issues += "周次间隔不规则（可能数字误读）"
        }
        return draft.copy(weeks = weeks.sorted())
    }

    /** 规则 6：教室字段串位（教室列里出现「教师/校区/教学班」字样）。 */
    private fun applyRoomRule(draft: CourseDraft, issues: MutableList<String>) {
        if (draft.room.isBlank()) return
        if (SUSPICIOUS_ROOM_WORDS.any { draft.room.contains(it) }) {
            issues += "教室字段疑似串位（含教师/校区字样）"
        }
    }

    private fun allWeeks(): List<Int> = (1..totalWeeks).toList()

    // ---------------- 跨条重叠 ----------------

    /** 8) 时间重叠：同星期 + 节次相交 + 周次有交集。 */
    private fun applyOverlap(drafts: List<CourseDraft>): List<CourseDraft> {
        val conflicts = findOverlaps(drafts)
        if (conflicts.isEmpty()) return drafts

        return drafts.mapIndexed { i, d ->
            val extra = conflicts[i] ?: return@mapIndexed d
            val all = (d.issues + extra).distinct()
            // 真冲突（同天、节次相交、周次也有交集）直接判 RED：
            // 默认不勾选，用户想导也必须自己点。原来只是 YELLOW，
            // 「全选」一把梭就会把两门课塞进同一格。
            d.copy(issues = all, confidence = Confidence.RED, selected = false)
        }
    }

    /** 返回「草稿下标 → 冲突说明」，没有冲突的下标不出现在结果里。 */
    private fun findOverlaps(drafts: List<CourseDraft>): Map<Int, List<String>> {
        val extra = HashMap<Int, MutableList<String>>()
        val text = "时间冲突（同一时段两门课）"
        val spans = drafts.map { WeekSpan(it.dayOfWeek, it.startSection, it.endSection, it.mask) }

        // 按输入下标升序消费冲突对，保证每条草稿的疑点顺序与逐对扫描时一致。
        for ((i, j) in OverlapRules.draftPairs(spans).sortedWith(compareBy({ it.first }, { it.second }))) {
            extra.getOrPut(i) { ArrayList() } += "与「${drafts[j].name}」$text"
            extra.getOrPut(j) { ArrayList() } += "与「${drafts[i].name}」$text"
        }
        return extra
    }

    // ---------------- 周次形态 ----------------

    /** 周次间隔突变：正常是等步长（每周 / 单周 / 双周），突变说明有数字读错。 */
    private fun irregular(weeks: List<Int>): Boolean {
        val sorted = weeks.sorted()
        val steps = sorted.zipWithNext { a, b -> b - a }.filter { it > 0 }
        if (steps.size < 3) return false
        val mode = steps.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return false
        val odd = steps.count { it != mode }
        return odd >= 2 && odd * 2 >= steps.size
    }

    // ---------------- 名称纠错 ----------------

    /** Levenshtein 纠错：距离 ≤ max(1, 长度/4) 且唯一命中才算（打平就放弃）。 */
    private fun correctName(name: String): String? {
        val clean = name.trim()
        if (clean.length < 3) return null

        val limit = (clean.length / 4).coerceAtLeast(1)
        var best: String? = null
        var bestDist = Int.MAX_VALUE
        var tie = false

        for (word in dictionary) {
            if (word == clean) return null
            if (kotlin.math.abs(word.length - clean.length) > limit) continue
            val d = levenshtein(clean, word)
            if (d !in 1..limit) continue

            when {
                d < bestDist -> {
                    bestDist = d
                    best = word
                    tie = false
                }
                d == bestDist -> tie = true
            }
        }
        return if (tie) null else best
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return prev[b.length]
    }

    private companion object {
        const val PLACEHOLDER_NAME = "(待补课名)"
        const val MISSING_NAME = "课名未识别，请补填后勾选导入"
        val SUSPICIOUS_ROOM_WORDS = listOf("教师", "校区", "教学班")
    }
}
