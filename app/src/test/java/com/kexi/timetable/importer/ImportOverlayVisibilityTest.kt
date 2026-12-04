package com.kexi.timetable.importer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导入遮罩与导入面板的互斥条件。
 *
 * ## 为什么需要这条测试
 *
 * `ImportSheet` 是 Dialog（独立窗口层），而「正在识别…」遮罩在主 composition 里，
 * **遮罩盖不住 Dialog**。两者同时可见时，用户看到的是
 * 「进度圈浮在导入面板背后、面板还亮着」—— 用户截图报的就是这个，
 * 原话是「这是什么鬼，为什么检测是这样的」。
 *
 * 触发路径是我自己在上一轮引入的：为了让失败信息能留在面板里，
 * 我把「选中文件后关闭面板」那一行删了，结果解析期间面板一直开着。
 *
 * 现在两处都有约束：
 * 1. 选中文件后立刻 `importSheetOpen = false`（RootScreen.pickImport）
 * 2. 遮罩条件带 `&& !importSheetOpen` 兜底
 *
 * 这条测试锁第 2 条。第 1 条在 Compose 里，没法用 JVM 单测覆盖。
 */
class ImportOverlayVisibilityTest {

    /**
     * 从 RootScreen.kt 里抽出遮罩可见性的判断表达式并求值。
     *
     * 不引 Compose 测试依赖（会拖慢整个单测），改成读源码断言：
     * 这条规则的价值在于「有人改动了条件」，读源码足够发现。
     */
    private fun overlayVisibleExpr(): String {
        val src = java.io.File(
            "src/main/java/com/kexi/timetable/ui/RootScreen.kt"
        ).readText()
        // 找 ImportingOverlay 前面最近的 visible = ... 行
        val idx = src.indexOf("ImportingOverlay(glass)")
        assertTrue("RootScreen 里找不到 ImportingOverlay", idx > 0)
        val head = src.substring(0, idx)
        val m = Regex("""visible\s*=\s*([^,\n]+),""").findAll(head).last()
        return m.groupValues[1].trim()
    }

    @Test
    fun `遮罩可见性必须排除面板打开的情况`() {
        val expr = overlayVisibleExpr()
        assertTrue(
            "遮罩条件应同时判断 isBusy 与 panel 状态，实际为：$expr",
            expr.contains("isBusy")
        )
        assertTrue(
            "遮罩条件必须排除面板打开（否则会盖不住 Dialog 而叠加），实际为：$expr",
            expr.contains("!importSheetOpen")
        )
    }

    /**
     * 选中文件后必须立刻收起面板。
     *
     * 这是主约束；遮罩条件那条只是兜底。两处任缺一个都会复现叠加。
     */
    @Test
    fun `选中文件后立刻关闭面板`() {
        val src = java.io.File(
            "src/main/java/com/kexi/timetable/ui/RootScreen.kt"
        ).readText()
        val idx = src.indexOf("importVm.parseUri(it)")
        assertTrue("找不到 parseUri 调用点", idx > 0)
        val before = src.substring(maxOf(0, idx - 400), idx)
        assertTrue(
            "parseUri 之前应先 importSheetOpen = false，实际上下文：\n$before",
            before.contains("importSheetOpen = false")
        )
    }
}