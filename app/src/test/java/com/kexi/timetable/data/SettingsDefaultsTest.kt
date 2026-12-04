package com.kexi.timetable.data

import com.kexi.timetable.data.prefs.Settings
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 设置默认值与档位映射守卫（行为等价重写 · P0-5）。
 *
 * 为什么单独测：这些数字直接决定用户打开 App 的第一眼——课块高度 64dp、圆角 16dp、
 * 玻璃默认档、可读性 0.3、对比度 1.1、模糊 25px。任何一个被"顺手调优"，
 * 用户看到的就是另一个 App（历史上「夜间模式太亮」「装了没变化」都源于改这里）。
 *
 * 对应不变性清单：INV-D-04。
 * 只读 `Settings` 数据类，不依赖 Android，纯 JVM 可跑。
 */
class SettingsDefaultsTest {

    private val s = Settings()

    @Test
    fun `默认值 37 项逐项锁定`() {
        // —— 当前选中（0 表示"还没选"，由播种逻辑填）——
        assertEquals("currentSemesterId", 0L, s.currentSemesterId)
        assertEquals("currentTimetableId", 0L, s.currentTimetableId)

        // —— 主题 ——
        assertEquals("themeMode 默认跟随系统", 0, s.themeMode)
        assertEquals("dynamicColor", true, s.dynamicColor)
        assertEquals("wallpaperId", 0, s.wallpaperId)
        assertEquals("wallpaperUri", null, s.wallpaperUri)
        assertEquals("seedColor", 0, s.seedColor)

        // —— 液态玻璃 ——
        assertEquals("glassEnabled", true, s.glassEnabled)
        assertEquals("blurLevel 默认档", 1, s.blurLevel)
        assertEquals("wallpaperSharpness 默认清晰", 0, s.wallpaperSharpness)
        assertEquals("refractionLevel 默认档", 1, s.refractionLevel)
        assertEquals("aberration", true, s.aberration)
        assertEquals("depth", true, s.depth)
        assertEquals("readabilityLevel 默认档", 1, s.readabilityLevel)
        assertEquals("contrastLevel 默认档", 1, s.contrastLevel)
        assertEquals("saturationLevel 默认档", 1, s.saturationLevel)

        // —— 课表显示 ——
        assertEquals("cellHeight", 64, s.cellHeight)
        assertEquals("morningCount", 4, s.morningCount)
        assertEquals("afternoonCount", 4, s.afternoonCount)
        assertEquals("cornerRadius", 16, s.cornerRadius)
        assertEquals("diagVerbosity 默认标准档", 1, s.diagVerbosity)
        assertEquals("showTeacher", true, s.showTeacher)
        assertEquals("showRoom", true, s.showRoom)
        assertEquals("showWeeks", true, s.showWeeks)
        assertEquals("showOtherWeekCourse 默认关闭", false, s.showOtherWeekCourse)

        // —— 提醒 ——
        assertEquals("reminderEnabled", true, s.reminderEnabled)
        assertEquals("reminderLead", 10, s.reminderLead)
        assertEquals("endReminderEnabled 默认关闭", false, s.endReminderEnabled)
        assertEquals("quietStart 23-00", 23 * 60, s.quietStart)
        assertEquals("quietEnd 07-00", 7 * 60, s.quietEnd)
        // 常驻后台默认关闭：它会挂一条通知栏常驻条，属于可见打扰，
        // 必须由用户主动开启。不开也能收到提醒（走系统精确闹钟）。
        assertEquals("keepAliveEnabled 默认关闭", false, s.keepAliveEnabled)

        // —— 三段作息起始时刻（默认值，用户可改）——
        assertEquals("morningStartMinute 默认 08:00", 8 * 60, s.morningStartMinute)
        assertEquals("afternoonStartMinute 默认 14:00", 14 * 60, s.afternoonStartMinute)
        assertEquals("eveningStartMinute 默认 19:00", 19 * 60, s.eveningStartMinute)

        // —— 动效 ——
        assertEquals("animeEnabled", true, s.animeEnabled)
        assertEquals("hapticsEnabled", true, s.hapticsEnabled)

        // —— 数据维护 ——
        // 0 = 从未做过同格重叠清洗；启动时会按版本号决定是否补跑一次
        assertEquals("overlapDedupeVersion 未清洗过", 0, s.overlapDedupeVersion)

        // 计数守卫：将来加了字段必须同时更新本测试
        val fields = Settings::class.java.declaredFields.count {
            !java.lang.reflect.Modifier.isStatic(it.modifiers) && !it.isSynthetic
        }
        assertEquals("Settings 字段数变了（新增字段必须先补默认值断言）", 37, fields)
    }

    @Test
    fun `档位映射 7 组逐档锁定`() {
        // readability：0 关 / 1 默认 0.3 / 2 强 1.0
        assertEquals(0f, s.copy(readabilityLevel = 0).readability, 1e-6f)
        assertEquals(0.3f, s.copy(readabilityLevel = 1).readability, 1e-6f)
        assertEquals(1.0f, s.copy(readabilityLevel = 2).readability, 1e-6f)

        // contrast：0.82 / 1.1 / 1.45
        assertEquals(0.82f, s.copy(contrastLevel = 0).contrast, 1e-6f)
        assertEquals(1.1f, s.copy(contrastLevel = 1).contrast, 1e-6f)
        assertEquals(1.45f, s.copy(contrastLevel = 2).contrast, 1e-6f)

        // saturation：0.35 / 1.1 / 1.85
        assertEquals(0.35f, s.copy(saturationLevel = 0).saturation, 1e-6f)
        assertEquals(1.1f, s.copy(saturationLevel = 1).saturation, 1e-6f)
        assertEquals(1.85f, s.copy(saturationLevel = 2).saturation, 1e-6f)

        // 内置渐变壁纸模糊：2 / 25 / 55 px
        assertEquals(2f, s.copy(blurLevel = 0).blurRadiusPx, 1e-6f)
        assertEquals(25f, s.copy(blurLevel = 1).blurRadiusPx, 1e-6f)
        assertEquals(55f, s.copy(blurLevel = 2).blurRadiusPx, 1e-6f)

        // 自定义背景模糊：0 / 8 / 22 px（默认清晰，用户选的照片不该被糊）
        assertEquals(0, s.copy(wallpaperSharpness = 0).customBlurRadiusPx)
        assertEquals(8, s.copy(wallpaperSharpness = 1).customBlurRadiusPx)
        assertEquals(22, s.copy(wallpaperSharpness = 2).customBlurRadiusPx)

        // 折射高度：0 / 60 / 110 px
        assertEquals(0f, s.copy(refractionLevel = 0).refractionHeightPx, 1e-6f)
        assertEquals(60f, s.copy(refractionLevel = 1).refractionHeightPx, 1e-6f)
        assertEquals(110f, s.copy(refractionLevel = 2).refractionHeightPx, 1e-6f)

        // 折射量：0 / -1.0 / -1.25
        assertEquals(0f, s.copy(refractionLevel = 0).refractionAmount, 1e-6f)
        assertEquals(-1.0f, s.copy(refractionLevel = 1).refractionAmount, 1e-6f)
        assertEquals(-1.25f, s.copy(refractionLevel = 2).refractionAmount, 1e-6f)
    }

    @Test
    fun `默认快照的派生值自洽`() {
        assertEquals("默认档 readability", 0.3f, s.readability, 1e-6f)
        assertEquals("默认档 contrast", 1.1f, s.contrast, 1e-6f)
        assertEquals("默认档 saturation", 1.1f, s.saturation, 1e-6f)
        assertEquals("默认档 blur", 25f, s.blurRadiusPx, 1e-6f)
        assertEquals("默认档 customBlur", 0, s.customBlurRadiusPx)
        assertEquals("默认档 refractionHeight", 60f, s.refractionHeightPx, 1e-6f)
        assertEquals("默认档 refractionAmount", -1.0f, s.refractionAmount, 1e-6f)
    }
}
