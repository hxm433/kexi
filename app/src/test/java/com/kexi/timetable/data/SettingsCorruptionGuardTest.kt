package com.kexi.timetable.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DataStore 损坏必须降级为空设置，不能抛 `CorruptionException`。
 *
 * ## 为什么这是 S1
 *
 * 修复前实测（模拟器 + debug 包，把 `files/datastore/settings.preferences_pb`
 * 覆写成 8 个 `0xFF` 字节，再冷启动）：
 * ```
 * FATAL EXCEPTION: main
 * androidx.datastore.core.CorruptionException: Unable to parse preferences proto.
 *     at androidx.datastore.preferences.PreferencesMapCompat$Companion.readFrom(PreferencesMapCompat.kt:34)
 * Caused by: InvalidProtocolBufferException: While parsing a protocol message,
 *            the input ended unexpectedly in the middle of a field.
 * ```
 * 应用**每次冷启动都闪退**，用户只能卸载重装 —— 而且重装会丢课表。
 *
 * 关键点：`uiScope` 的 `CoroutineExceptionHandler` 救不了这个场景。
 * 异常发生在 `settingsFlow` 的 `stateIn` **上游收集**时（读路径），
 * 不在任何一个 `uiScope.launch` 里。这是我做 `uiScope` 改造时漏掉的半边。
 *
 * ## 修复
 *
 * `preferencesDataStore(...)` 必须挂 `corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }`。
 * 代价是设置回默认值；课表数据在 Room 里，不受影响。
 *
 * ## 为什么用源码断言
 *
 * 触发真实损坏需要在设备上覆写文件（已实测一次）。把那种操作放进 JVM 单测既做不到
 * （DataStore 依赖 Android Context），也会让测试依赖外部状态。
 * 与 `DbMigrationGuardTest` 同一取舍：锁住「结构事实」。
 */
class SettingsCorruptionGuardTest {

    private val store = File("src/main/java/com/kexi/timetable/data/prefs/SettingsStore.kt")

    @Test
    fun `DataStore 声明必须挂 corruptionHandler`() {
        val t = store.readText()
        val idx = t.indexOf("preferencesDataStore(")
        assertTrue("找不到 preferencesDataStore 声明", idx > 0)
        // 取到该调用结束
        val end = t.indexOf(")", idx)
        val decl = t.substring(idx, if (end < 0) t.length else end)

        assertTrue(
            "preferencesDataStore 必须挂 corruptionHandler，否则文件损坏时冷启动闪退。" +
                "实测证据见本测试 KDoc。当前声明：$decl",
            decl.contains("corruptionHandler")
        )
        assertTrue(
            "损坏后的降级策略必须是「替换为空设置」（emptyPreferences），" +
                "而不是把异常继续抛给读取方",
            decl.contains("ReplaceFileCorruptionHandler") && decl.contains("emptyPreferences")
        )
    }

    /**
     * 读取路径不能是「裸的 `settingsDataStore.data`」而不带任何恢复手段 ——
     * 那正是修复前的形态。这里检查同一个文件里既有 handler 又有 `.data`，
     * 防止有人把 handler 删了却留着读取。
     */
    @Test
    fun `读取路径与损坏处理在同一处声明`() {
        val t = store.readText()
        assertTrue("应当仍在读 settingsDataStore.data", t.contains("settingsDataStore.data"))
        assertTrue("但必须同时有 corruptionHandler 兜底", t.contains("corruptionHandler"))
    }
}