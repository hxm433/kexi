package com.kexi.timetable.domain.time

/**
 * 可归一的周次区间描述。
 *
 * parity：0 = 每周（步长 1 或单周），1 = 单周（步长 2 且首周为奇数），2 = 双周（步长 2 且首周为偶数）。
 */
data class WeekBand(val first: Int, val last: Int, val parity: Int)

/**
 * 64 位周次掩码：第 w 周对应 bit(w-1)，w ∈ 1..63（避开 bit63 符号位）。
 *
 * 这是本 App 周次模型的全部——不再有 startWeek/endWeek/周类型三件套，
 * 单双周、跳周、补周都是同一个 Long 的不同位型。
 */
@JvmInline
value class WeekMask(val bits: Long) {

    operator fun contains(week: Int): Boolean =
        week in 1..63 && (bits and (1L shl (week - 1))) != 0L

    infix fun and(other: WeekMask): WeekMask = WeekMask(bits and other.bits)

    infix fun or(other: WeekMask): WeekMask = WeekMask(bits or other.bits)

    /** 差集：this - other。按周拆分移动时用来算「不冲突的那部分」。 */
    infix fun minus(other: WeekMask): WeekMask = WeekMask(bits and other.bits.inv())

    fun isEmpty(): Boolean = bits == 0L

    fun count(): Int = java.lang.Long.bitCount(bits)

    fun weeks(): List<Int> = (1..63).filter { it in this }

    /** 连续段合并：1,2,3,5 → [1..3, 5..5] */
    fun ranges(): List<IntRange> {
        val ws = weeks()
        if (ws.isEmpty()) return emptyList()
        val out = ArrayList<IntRange>()
        var start = ws[0]
        var prev = ws[0]
        for (w in ws.drop(1)) {
            if (w == prev + 1) {
                prev = w
            } else {
                out += start..prev
                start = w
                prev = w
            }
        }
        out += start..prev
        return out
    }

    /** 人读格式：1-8,10-16；纯单/纯双步长区间压缩为 1-15单 / 2-16双。 */
    fun display(): String {
        val band = band()
        if (band != null && band.parity != 0) {
            val suffix = if (band.parity == 1) "单" else "双"
            return "${band.first}-${band.last}$suffix"
        }
        return ranges().joinToString(",") { r ->
            if (r.first == r.last) "${r.first}" else "${r.first}-${r.last}"
        }
    }

    companion object {
        val NONE = WeekMask(0L)

        fun of(range: IntRange): WeekMask {
            var m = 0L
            // 裁剪后再迭代，理由同 [parse]：不能把调用方传入的区间上界当循环次数。
            // 区间为空（first > 63 或 last < 1）时 coerce 后会出现 first > last，循环自然不执行。
            for (w in range.first.coerceAtLeast(1)..range.last.coerceAtMost(63)) {
                m = m or (1L shl (w - 1))
            }
            return WeekMask(m)
        }

        fun of(vararg weeks: Int): WeekMask {
            var m = 0L
            for (w in weeks) if (w in 1..63) m = m or (1L shl (w - 1))
            return WeekMask(m)
        }

        fun all(count: Int): WeekMask {
            val n = count.coerceIn(0, 63)
            return if (n == 0) NONE else WeekMask((1L shl n) - 1)
        }

        fun odd(count: Int = 63): WeekMask = WeekMask(
            (1..count.coerceIn(0, 63)).filter { it % 2 == 1 }
                .fold(0L) { acc, w -> acc or (1L shl (w - 1)) }
        )

        fun even(count: Int = 63): WeekMask = WeekMask(
            (1..count.coerceIn(0, 63)).filter { it % 2 == 0 }
                .fold(0L) { acc, w -> acc or (1L shl (w - 1)) }
        )

        /**
         * 解析课表里常见的周次写法：
         * `1-16` / `1-16单` / `1-16双` / `5` / `1,3,5-9` / `1、3、5` / `1-8,10-16`
         * 解析失败返回 null（调用方决定是报错还是跳过）。
         */
        fun parse(text: String): WeekMask? {
            val raw = text.trim()
            if (raw.isEmpty()) return null
            var acc = 0L
            val segments = raw.split(',', '，', '、', ';', '；', ' ')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (segments.isEmpty()) return null

            for (seg in segments) {
                var s = seg
                var parity = 0 // 0 全部 1 单 2 双
                if (s.endsWith("单")) { parity = 1; s = s.dropLast(1) }
                else if (s.endsWith("双")) { parity = 2; s = s.dropLast(1) }
                s = s.removeSuffix("周").trim()

                val range = when {
                    s.contains('-') || s.contains('~') -> {
                        val parts = s.split('-', '~')
                        if (parts.size != 2) return null
                        val a = parts[0].trim().toIntOrNull() ?: return null
                        val b = parts[1].trim().toIntOrNull() ?: return null
                        if (a > b) b..a else a..b
                    }
                    else -> {
                        val v = s.toIntOrNull() ?: return null
                        v..v
                    }
                }
                // **先裁剪到 1..63 再迭代**。直接 `for (w in range)` 是把用户输入当循环上界：
                // 「1-999999999」要空转 10 亿次（实测约 250ms），而周次只有 1..63 是有效的。
                // 一百个这样的段就能让导入卡 25 秒 —— 纯本地输入也能把自己拖住。
                // 裁剪不改变结果：越界值本来就被 `continue` 跳过。
                for (w in range.first.coerceAtLeast(1)..range.last.coerceAtMost(63)) {
                    val ok = when (parity) {
                        1 -> w % 2 == 1
                        2 -> w % 2 == 0
                        else -> true
                    }
                    if (ok) acc = acc or (1L shl (w - 1))
                }
            }
            return if (acc == 0L) null else WeekMask(acc)
        }
    }
}
/**
 * 把掩码归一成「首周-末周 + 单双周」。仅当相邻周次步长一致时成立（步长 1 = 每周，步长 2 = 单/双周），
 * 混合步长返回 null，调用方沿用逗号区间写法以保留全部周次。
 */
fun WeekMask.band(): WeekBand? {
    val ws = weeks()
    if (ws.isEmpty()) return null
    if (ws.size == 1) return WeekBand(ws[0], ws[0], 0)
    val step = ws[1] - ws[0]
    for (i in 1 until ws.size) {
        if (ws[i] - ws[i - 1] != step) return null
    }
    return when (step) {
        1 -> WeekBand(ws.first(), ws.last(), 0)
        2 -> WeekBand(ws.first(), ws.last(), if (ws.first() % 2 == 1) 1 else 2)
        else -> null
    }
}
