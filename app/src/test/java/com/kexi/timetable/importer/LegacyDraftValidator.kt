package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.DraftValidator

/*
 * 【测试专用 · 对照实现】原文逐字复制自
 *   app/src/main/java/com/kexi/timetable/importer/parser/DraftValidator.kt
 * 仅改类名，逻辑一字未改。不得修改。
 */

class LegacyDraftValidator(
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
            .distinctBy { "${it.name}|${it.dayOfWeek}|${it.startSection}|${it.endSection}|${it.mask.bits}" }
        // 再查跨条重叠
        return applyOverlap(perEntry)
    }

    private fun validateOne(input: CourseDraft): CourseDraft? {
        var d = input
        val issues = ArrayList<String>()

        // 1) 课名词典纠错
        if (d.name.isNotBlank() && dictionary.isNotEmpty()) {
            val fixed = correctName(d.name)
            if (fixed != null && fixed != d.name) {
                issues += "课名已按词典纠正：${d.name} → $fixed"
                d = d.copy(name = fixed)
            }
        }

        // 7) 课名缺失
        if (d.name.isBlank()) {
            return d.copy(
                name = "(待补课名)",
                issues = (issues + "课名未识别，请补填后勾选导入").distinct(),
                confidence = Confidence.RED,
                selected = false
            )
        }

        // 2) 节次越界
        var start = d.startSection
        var end = d.endSection
        // 起点就超出表体、或起止倒置：这条数据没法定位到格子上。
        // 以前是**裁剪**成 12-12 —— 等于凭空造一门「第 12 节」的课，
        // 用户会以为课表错了。现在直接丢弃并留下 warning。
        if (start < 1 || start > maxSection || end < start) {
            dropped += "「${d.name}」节次 $start-$end 超出范围(1-$maxSection)，已跳过"
            return null
        }
        if (end > maxSection) {
            val ne = end.coerceAtMost(maxSection)
            issues += "节次 $start-$end 超出合理范围(1-$maxSection)，已调整为 $start-$ne"
            end = ne
        }

        // 3) 周次为空
        var weeks = d.weeks
        if (weeks.isEmpty()) {
            issues += "周次为空，已按全部 $totalWeeks 周处理"
            weeks = (1..totalWeeks).toList()
        }

        // 4) 周次越界
        val over = weeks.filter { it > totalWeeks || it < 1 }
        if (over.isNotEmpty()) {
            issues += "周次 ${over.joinToString(",")} 超出范围(1-$totalWeeks)，已裁剪"
            weeks = weeks.filter { it in 1..totalWeeks }
            if (weeks.isEmpty()) weeks = (1..totalWeeks).toList()
        }

        // 5) 周次间隔不规则
        if (weeks.size >= 4 && irregular(weeks)) {
            issues += "周次间隔不规则（可能数字误读）"
        }

        // 6) 教室字段串位
        if (d.room.isNotBlank() && listOf("教师", "校区", "教学班").any { d.room.contains(it) }) {
            issues += "教室字段疑似串位（含教师/校区字样）"
        }

        val all = (d.issues + issues).distinct()
        return d.copy(
            startSection = start,
            endSection = end,
            weeks = weeks.sorted(),
            issues = all,
            confidence = if (all.isEmpty()) Confidence.GREEN else Confidence.YELLOW
        )
    }

    /** 8) 时间重叠：同星期 + 节次相交 + 周次有交集。 */
    private fun applyOverlap(drafts: List<CourseDraft>): List<CourseDraft> {
        val extra = HashMap<Int, MutableList<String>>()
        for (i in drafts.indices) {
            val a = drafts[i]
            for (j in i + 1 until drafts.size) {
                val b = drafts[j]
                if (a.dayOfWeek != b.dayOfWeek) continue
                if (a.startSection > b.endSection || a.endSection < b.startSection) continue
                if (a.weeks.intersect(b.weeks.toSet()).isEmpty()) continue
                extra.getOrPut(i) { ArrayList() } += "与「${b.name}」时间冲突（同一时段两门课）"
                extra.getOrPut(j) { ArrayList() } += "与「${a.name}」时间冲突（同一时段两门课）"
            }
        }
        if (extra.isEmpty()) return drafts
        return drafts.mapIndexed { i, d ->
            val e = extra[i] ?: return@mapIndexed d
            val all = (d.issues + e).distinct()
            // 真冲突（同天、节次相交、周次也有交集）直接判 RED：
            // 默认不勾选，用户想导也必须自己点。原来只是 YELLOW，
            // 「全选」一把梭就会把两门课塞进同一格。
            d.copy(issues = all, confidence = Confidence.RED, selected = false)
        }
    }

    /** 周次间隔突变：正常是等步长（每周 / 单周 / 双周），突变说明有数字读错。 */
    private fun irregular(weeks: List<Int>): Boolean {
        val sorted = weeks.sorted()
        val steps = sorted.zipWithNext { a, b -> b - a }.filter { it > 0 }
        if (steps.size < 3) return false
        val mode = steps.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return false
        val odd = steps.count { it != mode }
        return odd >= 2 && odd * 2 >= steps.size
    }

    /** Levenshtein 纠错：距离 ≤ max(1, 长度/4) 且唯一命中才算。 */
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
            if (d in 1..limit) {
                if (d < bestDist) {
                    bestDist = d
                    best = word
                    tie = false
                } else if (d == bestDist) {
                    tie = true
                }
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
}
