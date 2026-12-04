package com.kexi.timetable.ui.schedule

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 课程块的拉伸手柄**不能只在多节时出现**。
 *
 * ## 缺陷（用户报告）
 *
 * 「缩短为一节课时，无法拉长」
 *
 * `CourseBlock.kt` 原来写的是：
 * ```kotlin
 * val tall = block.span >= 2
 * if (!ghost && tall) { /* 拉伸手柄 */ }
 * ```
 *
 * 把一门课从 2 节缩到 1 节后，`tall` 变 false → 手柄消失 → **再也无法拉回来**，
 * 只能删掉重建。而 1 节恰恰是最需要手柄的边界状态。
 *
 * ## 为什么用源码断言
 *
 * 手柄的显隐是 Compose 组合期逻辑，需要 `compose-ui-test` 才能在 JVM 里跑；
 * 项目 `testImplementation` 只有 junit + org.json，引入它属新增依赖。
 * 而「手柄条件里不能有 tall / span >= 2」这个事实完全可以用文本结构锁住 ——
 * 与 `DbMigrationGuardTest` / `CourseEditorStateKeyTest` 同一取舍。
 *
 * 真机验证另做：模拟器上把课程缩到 1 节，手柄仍可见、可拖回 2 节。
 */
class CourseBlockResizeHandleTest {

    private val file = File("src/main/java/com/kexi/timetable/ui/schedule/CourseBlock.kt")

    @Test
    fun `拉伸手柄的条件不能包含 tall`() {
        val src = file.readText()
        // 找到手柄那一段：从「拉伸把手」注释到 pointerInput
        val marker = "下边缘拉伸把手"
        val i = src.indexOf(marker)
        assertTrue("找不到手柄注释，测试与代码脱节了", i > 0)
        val seg = src.substring(i, minOf(i + 600, src.length))

        // 提取 if 条件行
        val condLine = seg.lineSequence().firstOrNull { it.trimStart().startsWith("if (") }
            ?: error("手柄的 if 条件行没找到")

        assertFalse(
            "手柄条件不能依赖 tall（span >= 2），否则缩到 1 节后手柄消失、无法再拉长。" +
                "当前条件：${condLine.trim()}",
            condLine.contains("tall") || condLine.contains("span >=")
        )
        assertTrue(
            "手柄应对所有非 ghost 块可见，当前条件：${condLine.trim()}",
            condLine.contains("!ghost")
        )
    }

    /**
     * 单节块高度只有 56–76dp，手柄若固定 14dp 会占 25% 并与点击区打架，
     * 所以必须有自适应（或至少一个单节分支）。
     */
    @Test
    fun `手柄高度对单节块自适应`() {
        val src = file.readText()
        assertTrue(
            "手柄高度应有单节块的自适应分支（handleH），否则 56dp 的块被手柄吃掉 1/4",
            src.contains("handleH")
        )
        assertFalse(
            "手柄高度不应再是写死的 14.dp（tall 分支里可以用，但必须经由 handleH 变量）",
            Regex("""\.height\(\s*14\.dp\s*\)""").containsMatchIn(src)
        )
    }

    /** 拖拽时 clamping 的下界必须是 block.start，允许从 1 节拉起。 */
    @Test
    fun `拉伸下界允许单节`() {
        val src = file.readText()
        assertTrue(
            "拉伸的 coerceIn 下界应是 block.start（不是 start + 1），否则单节块拉不动",
            src.contains("coerceIn(block.start, sectionCount)")
        )
    }
}