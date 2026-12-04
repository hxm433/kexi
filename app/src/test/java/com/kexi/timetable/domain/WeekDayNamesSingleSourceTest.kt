package com.kexi.timetable.domain

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 星期名必须只有一处定义（`WeekDayNames`）。
 *
 * ## 为什么需要这条守卫
 *
 * 这套字符串原本在 8 个文件里各写一遍。收敛之后我仍然漏了三处：
 *
 * 1. `RootScreen.kt` 的 `private val DAY_CN = WeekDayNames.FULL` 后又
 *    `DAY_CN[dayOfWeek - 1]` 直接索引 —— 绕过了单字/双字的越界兜底，
 *    而其他位置同语义用的是 `WeekDayNames.full()`。同一「取星期名」的动作
 *    分成两种健壮性，靠人记住「哪处安全」不可持续。
 * 2. `TableGridParser.kt` 的 `t.last() in "一二三四五六日天"` —— 另一份硬编码，
 *    多了一个「天」（「礼拜天」容错）。它不会崩，但一旦有人给 `WeekDayNames.SINGLE`
 *    加字，这里不会跟着变。
 * 3. 上面那处的等价形态：只要有人复制粘贴旧代码，硬编码就会回来。
 *
 * 收口靠人肉 review 是靠不住的 —— 这份守卫让「忘记收口」变成测试失败。
 *
 * ## 判定规则
 *
 * 除 `WeekDayNames.kt` 外，任何 `.kt` 文件**不得**出现：
 * - 字面量 `"一二三四五六日"`
 * - 以 `listOf("周` 开头的星期列表
 * - 含 `"…日天"` 这类扩展形态
 *
 * 注释行豁免（说明性文字允许提到这些字符串）。
 */
class WeekDayNamesSingleSourceTest {

    private val root = File("src/main/java")
    private val allowFile = "WeekDayNames.kt"

    /** 禁止出现的字面形态。 */
    private val forbidden = listOf(
        "\"一二三四五六日\"",
        "listOf(\"周一\"",
        "\"一二三四五六日天\"",
    )

    private fun violatingLines(): List<String> {
        val out = ArrayList<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != allowFile }
            .forEach { f ->
                f.readLines().forEachIndexed { i, raw ->
                    val s = raw.trim()
                    // 注释行豁免：KDoc / 行注释里可以提到这些字符串
                    if (s.startsWith("*") || s.startsWith("//") || s.startsWith("/*")) return@forEachIndexed
                    if (forbidden.any { it in raw }) {
                        val rel = f.path.replace("\\", "/")
                            .substringAfter("com/kexi/timetable/", f.name)
                        out.add("$rel:${i + 1}  ${s.take(90)}")
                    }
                }
            }
        return out
    }

    @Test
    fun `星期名字面量只允许出现在 WeekDayNames`() {
        val bad = violatingLines()
        assertTrue(
            "以下位置硬编码了星期名，应收敛到 WeekDayNames：" +
                bad.joinToString("\n  ", prefix = "\n  ") +
                "\n修复：用 WeekDayNames.SINGLE / WeekDayNames.FULL / " +
                "WeekDayNames.single(d) / WeekDayNames.full(d)。",
            bad.isEmpty()
        )
    }

    /**
     * `WeekDayNames.FULL` 的别名变量（如 `private val DAY_CN = WeekDayNames.FULL`）
     * 往往下一步就是直接索引、绕过兜底。允许存在，但禁止用它做裸索引。
     */
    @Test
    fun `不允许对星期名列表做裸索引`() {
        val bad = ArrayList<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { f ->
                f.readLines().forEachIndexed { i, raw ->
                    val s = raw.trim()
                    if (s.startsWith("*") || s.startsWith("//")) return@forEachIndexed
                    // 形如 DAY_CN[x - 1] 或 FULL[x - 1]
                    if (Regex("""\b(DAY_CN|WeekDayNames\.FULL|FULL)\s*\[[^\]]*-\s*1\]""").containsMatchIn(raw)) {
                        val rel = f.path.replace("\\", "/")
                            .substringAfter("com/kexi/timetable/", f.name)
                        bad.add("$rel:${i + 1}  $s")
                    }
                }
            }
        assertTrue(
            "存在对星期名列表的裸索引，越界会 StringIndexOutOfBoundsException：" +
                bad.joinToString("\n  ", prefix = "\n  ") +
                "\n修复：改用 WeekDayNames.single(d) / WeekDayNames.full(d)，越界返回 \"?\"。",
            bad.isEmpty()
        )
    }
}