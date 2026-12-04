package com.kexi.timetable.importer.parser

import com.kexi.timetable.domain.time.WeekMask
import com.kexi.timetable.importer.rule.RulePack

/**
 * 周次表达式的唯一语法入口。
 *
 * [parse] 承接原 `parseWeeks` 的全部写法（`1-16` / `1~16` / `1-16单` / `第1-16周` /
 * `1,3,5` / `全周` 等），结果与 `WeekMask.all(totalWeeks)` 求交；
 * [find] 承接原 `CellText.weeksOf` 的三段优先级（带「周」字 → 无「周」字括号
 * `1-16(单)` → 前缀 `单周1-16`），含 800 字符切段与正则缓存。
 */
object WeekExpr {

    /** 完整周次写法 → 掩码；解析失败返回 null。 */
    fun parse(raw: String, totalWeeks: Int, pack: RulePack = RulePack.GENERAL): WeekMask? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (s == "全周" || s == "全部" || s == "每周") return WeekMask.all(totalWeeks)

        // 单双周：异常输入可能同时含"单"和"双"，分别处理而非 when 只取其一
        var oddOnly = false
        var evenOnly = false
        if (s.contains("单")) { oddOnly = true; s = s.replace("单周", "").replace("单", "") }
        if (s.contains("双")) { evenOnly = true; s = s.replace("双周", "").replace("双", "") }
        s = s.replace("第", "").replace("周", "").replace("(", "").replace(")", "")
            .replace("（", "").replace("）", "").replace(" ", "")

        val out = LinkedHashSet<Int>()
        for (part in splitByWeekSeparators(s, pack)) {
            val p = part.trim()
            if (p.isEmpty()) continue
            val range = p.split('-', '~', '—', '–', '至')
            if (range.size == 2) {
                val a = range[0].toIntOrNull() ?: return null
                val b = range[1].toIntOrNull() ?: return null
                val lo = minOf(a, b)
                val hi = maxOf(a, b)
                // **先裁剪到 1..totalWeeks 再收集**，而且不能把用户输入当循环上界。
                //
                // 原写法 `for (w in a..b) out += w` 有两个问题，实测都成立：
                //  1. 表格里填「1-999999999」→ 循环 10 亿次；
                //  2. 更糟的是 `out` 是 LinkedHashSet<Integer>，会把 10 亿个 Integer 装箱存进去
                //     —— 512MB 堆下直接 OutOfMemoryError（已用最小程序实测），导入崩溃。
                // 裁剪不影响正确性：结果本来就要与 `WeekMask.all(totalWeeks)` 求交。
                for (w in lo.coerceAtLeast(1)..hi.coerceAtMost(totalWeeks)) out += w
            } else {
                val n = p.toIntOrNull() ?: return null
                out += n
            }
        }
        if (out.isEmpty()) return null

        var mask = WeekMask.of(*out.toIntArray())
        if (oddOnly) mask = mask and WeekMask.odd(63)
        if (evenOnly) mask = mask and WeekMask.even(63)
        mask = mask and WeekMask.all(totalWeeks)
        return mask.takeIf { !it.isEmpty() }
    }

    /** 在一段文本里找周次写法 → 掩码；找不到或解析失败返回 null。 */
    fun find(text: String, totalWeeks: Int, pack: RulePack = RulePack.GENERAL): WeekMask? {
        findWeekRange(text, weekRangeRegex(pack))?.let { m ->
            val parity = m.groupValues[2].takeIf { it.isNotEmpty() } ?: ""
            // 带「周」字的既有写法命中即返回：不再回落到无「周」字的 fallback
            return parse(m.groupValues[1] + parity, totalWeeks, pack)
        }
        parityFallback(text, WEEK_PAREN_PARITY, exprGroup = 1, parityGroup = 2)
            ?.let { return parse(it.first + it.second, totalWeeks, pack) }
        parityFallback(text, WEEK_PREFIX_PARITY, exprGroup = 2, parityGroup = 1)
            ?.let { return parse(it.first + it.second, totalWeeks, pack) }
        return null
    }
}

/**
 * 单次正则匹配的输入长度上限。
 *
 * `WEEK_RANGE` 含「数字 + 可选的区间后缀 + 可选的逗号列表」这层嵌套量词，
 * 在**没有结尾「周」字**的长文本上会深度回溯。实测（JDK 21 / Android 同族实现）：
 * 2400 字符以上直接 `StackOverflowError` —— 不是慢，是**崩**。
 *
 * 合法周次表达式最长约 180 字符（1,2,…,63 全枚举）或 609 字符（带空格写法），
 * 远小于此阈值，所以按行 + 按段切分不会改变任何合法输入的解析结果。
 */
private const val MAX_REGEX_INPUT = 800

/**
 * 周次表达式片段 = 数字 / 数字区间 / 逗号顿号分隔的上述列表，直接内联在两个 fallback 正则里。
 */

/** 无「周」字括号标记：`1-16(单)` / `1-16（双）`（第 1 组 = 表达式，第 2 组 = 单/双）。 */
internal val WEEK_PAREN_PARITY = Regex(
    "([0-9]{1,2}(?:\\s*[-~—–至]\\s*[0-9]{1,2})?" +
        "(?:\\s*[,，、;；]\\s*[0-9]{1,2}(?:\\s*[-~—–至]\\s*[0-9]{1,2})?)*)" +
        "\\s*[（(]\\s*(单|双)\\s*[)）]"
)

/** 单/双周前缀写法：`单周1-16` / `双周 3-16`（第 1 组 = 单/双，第 2 组 = 表达式）。 */
internal val WEEK_PREFIX_PARITY = Regex(
    "(单|双)\\s*周\\s*(?:第\\s*)?(?:[0-9]{1,2}(?:\\s*[-~—–至]\\s*[0-9]{1,2})?" +
        "(?:\\s*[,，、;；]\\s*[0-9]{1,2}(?:\\s*[-~—–至]\\s*[0-9]{1,2})?)*)"
)

/**
 * fallback 只认含区间或列表的表达式：`201(单)` 这类纯数字后接括号不是周次，
 * 而是学号/教室号残片，命中它会把整门课错判成单周。
 */
internal fun hasWeekSpanOrList(expr: String): Boolean =
    expr.any { it in "-~—–至,，、;；" }

/** 在长文本上按 [MAX_REGEX_INPUT] 切段枚举匹配，避免 fallback 正则吃到爆栈长度。 */
private fun parityMatches(text: String, regex: Regex): Sequence<MatchResult> {
    if (text.length <= MAX_REGEX_INPUT) return regex.findAll(text)
    return sequence {
        for (line in text.lineSequence()) {
            var i = 0
            while (i < line.length) {
                val end = minOf(i + MAX_REGEX_INPUT, line.length)
                yieldAll(regex.findAll(line.substring(i, end)))
                if (end == line.length) break
                i = end
            }
        }
    }
}

/** 取第一个「表达式合格」的标记；不合格的匹配（如 `201(单)`）继续往后找。 */
private fun parityFallback(
    text: String,
    regex: Regex,
    exprGroup: Int,
    parityGroup: Int
): Pair<String, String>? {
    for (m in parityMatches(text, regex)) {
        val expr = m.groupValues[exprGroup]
        if (!hasWeekSpanOrList(expr)) continue
        return expr to m.groupValues[parityGroup]
    }
    return null
}

/**
 * 在长文本里安全地找周次表达式。
 *
 * 短文本走原路径（行为完全不变）；超长文本先按行、再按 [MAX_REGEX_INPUT] 切段，
 * 逐段匹配取第一个命中。这样既保住既有解析行为，又不会让正则吃到会让它爆栈的长度。
 */
private fun findWeekRange(text: String, regex: Regex): MatchResult? {
    if (text.length <= MAX_REGEX_INPUT) return regex.find(text)
    for (line in text.lineSequence()) {
        var i = 0
        while (i < line.length) {
            val end = minOf(i + MAX_REGEX_INPUT, line.length)
            regex.find(line.substring(i, end))?.let { return it }
            if (end == line.length) break
            i = end
        }
    }
    return null
}

/**
 * 周次正则，分隔符 = 默认集合 ∪ 规则包集合（扩展而非替换）。
 *
 * 结构、区间写法（`- ~ — –`）、单双周组位置与原 `WEEK_RANGE` 逐字一致，
 * 只把内联的 `[,，、]` 换成由 [RulePack.weekSeparators] 拼出的等价交替式：
 * 默认包多出的 `; ；` 与 `parse` 的切分集合对齐，其他写法的匹配结果不变。
 * 编译结果按分隔符集合缓存 —— 这个正则每行文本都要匹配，不能每次重新编译。
 */
internal fun weekRangeRegex(pack: RulePack): Regex {
    val seps = weekSeparatorSet(pack)
    val listSep = seps.joinToString("|") { Regex.escape(it) }
    return WEEK_RANGE_CACHE.getOrPut(seps.joinToString("\u0000")) {
        Regex(
            "([0-9]{1,2}(?:\\s*[-~—–]\\s*[0-9]{1,2})?(?:\\s*(?:$listSep)\\s*[0-9]{1,2})*)" +
                "\\s*周\\s*[（(]?\\s*(单|双)?\\s*[)）]?"
        )
    }
}

private val WEEK_RANGE_CACHE = java.util.concurrent.ConcurrentHashMap<String, Regex>()

/**
 * 周次列表分隔符 = 默认集合 ∪ 规则包集合（**扩展而非替换**）。
 *
 * 取并集是为了零回归：自定义包只加 `/` 时，原有的 `, ， 、 ; ；` 仍然生效。
 * [RulePack.DEFAULT_WEEK_SEPARATORS] 与原 `split(',', '，', '、', ';', '；')` 逐字等价。
 */
private fun weekSeparatorSet(pack: RulePack): List<String> =
    (RulePack.DEFAULT_WEEK_SEPARATORS + pack.weekSeparators)
        .filter { it.isNotEmpty() }
        .distinct()

private fun splitByWeekSeparators(text: String, pack: RulePack): List<String> {
    val seps = weekSeparatorSet(pack)
    if (seps.isEmpty()) return listOf(text)
    return text.split(*seps.toTypedArray())
}