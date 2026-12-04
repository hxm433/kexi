package com.kexi.timetable.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 课程编辑面板的 `remember` 必须以「正在编辑的课程」为 key。
 *
 * ## 缺陷（R5 真机走查发现）
 *
 * 修复前实测（模拟器 + debug 包）：
 *  1. 点「添加课程」，输入课名 `Math`，保存 → 课表出现 Math
 *  2. 点该课程块 → 详情 → 点「编辑」
 *  3. 编辑面板里**课名/教师/教室/备注/学分全部为空**，只有周次正确显示 `1-16`
 *  4. 此时点「保存」，课名被写成空串 —— 静默数据破坏
 *
 * 根因：`var name by remember { mutableStateOf(editing?.course?.name ?: "") }` 全部无 key。
 * 面板虽写在 `if (editorOpen)` 里，但当「添加」与「编辑」在相近帧切换时，
 * Compose 会复用同一个 remember slot，state 沿用上一种模式的值（新建时是空串）。
 *
 * ## 为什么用源码断言
 *
 * Compose 的 remember slot 复用行为需要 Compose 运行时 + 设备才能复现；
 * 项目没有 Compose UI 测试依赖（`testImplementation` 仅 junit + org.json）。
 * 引入 `compose-ui-test` 属新增依赖，且这个缺陷的形态完全可以用文本结构锁住：
 * 「这 8 个 remember 必须带 key」。
 *
 * 与 `DbMigrationGuardTest` / `SettingsCorruptionGuardTest` 同一取舍。
 */
class CourseEditorStateKeyTest {

    private val file = File("src/main/java/com/kexi/timetable/ui/CourseEditorSheet.kt")

    /** 面板初始化 state 的字段，一个都不能漏。 */
    private val stateVars = listOf(
        "name", "teacher", "room", "note", "category", "colorArgb", "credit"
    )

    @Test
    fun `每个可变字段的 remember 都必须带 key`() {
        val t = file.readText()
        val missing = stateVars.filter { v ->
            // 匹配 `var name by remember(...)` —— 括号内必须有内容
            val withKey = Regex("""var\s+$v\s+by\s+remember\s*\(\s*\w""").containsMatchIn(t)
            val noKey = Regex("""var\s+$v\s+by\s+remember\s*\{""").containsMatchIn(t)
            // 有 key 且没有无 key 形态才算合格
            !(withKey && !noKey)
        }
        assertTrue(
            "以下字段的 remember 缺少 key，会导致「编辑」时沿用上一次「添加」的空值：" +
                "$missing。修复方式见本测试 KDoc。",
            missing.isEmpty()
        )
    }

    @Test
    fun `slots 列表的 remember 也必须带 key`() {
        val t = file.readText()
        assertTrue(
            "slots 是 mutableStateListOf，无 key 时编辑别的课会沿用上一次的时段",
            Regex("""val\s+slots\s*=\s*remember\s*\(\s*\w""").containsMatchIn(t)
        )
        assertTrue(
            "不应再有裸的 `val slots = remember {`",
            !Regex("""val\s+slots\s*=\s*remember\s*\{""").containsMatchIn(t)
        )
    }

    @Test
    fun `key 用的是课程 id 而不是整个对象`() {
        val t = file.readText()
        assertTrue(
            "应以 editing?.course?.id 作 key：用整个 CourseWithSlots 当 key 时，" +
                "任何字段变化（如改教师后回到面板）都会重置用户正在输入的内容",
            t.contains("val editingKey = editing?.course?.id")
        )
    }
}