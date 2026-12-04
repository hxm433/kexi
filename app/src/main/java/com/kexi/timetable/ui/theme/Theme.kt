package com.kexi.timetable.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import com.kexi.timetable.data.prefs.Settings
import com.kexi.timetable.ui.glass.GlassMotion

val LightScheme: ColorScheme = lightColorScheme(
    primary = Palette.LightPrimary,
    onPrimary = Palette.LightOnPrimary,
    primaryContainer = Palette.LightPrimaryContainer,
    onPrimaryContainer = Palette.LightOnPrimaryContainer,
    secondary = Palette.LightSecondary,
    secondaryContainer = Palette.LightSecondaryContainer,
    onSecondaryContainer = Palette.LightOnSecondaryContainer,
    tertiary = Palette.LightTertiary,
    tertiaryContainer = Palette.LightTertiaryContainer,
    onTertiaryContainer = Palette.LightOnTertiaryContainer,
    error = Palette.LightError,
    errorContainer = Palette.LightErrorContainer,
    onErrorContainer = Palette.LightOnErrorContainer,
    background = Palette.LightSurface,
    surface = Palette.LightSurface,
    surfaceVariant = Palette.LightSurfaceVariant,
    onSurface = Palette.LightOnSurface,
    onSurfaceVariant = Palette.LightOnSurfaceVariant,
    outline = Palette.LightOutline,
    outlineVariant = Palette.LightOutlineVariant,
    surfaceContainerLowest = Palette.LightSurfaceLowest,
    surfaceContainerLow = Palette.LightSurfaceLow,
    surfaceContainer = Palette.LightSurfaceContainer,
    surfaceContainerHigh = Palette.LightSurfaceHigh,
    surfaceContainerHighest = Palette.LightSurfaceHighest
)

val DarkScheme: ColorScheme = darkColorScheme(
    primary = Palette.DarkPrimary,
    onPrimary = Palette.DarkOnPrimary,
    primaryContainer = Palette.DarkPrimaryContainer,
    onPrimaryContainer = Palette.DarkOnPrimaryContainer,
    secondary = Palette.DarkSecondary,
    secondaryContainer = Palette.DarkSecondaryContainer,
    onSecondaryContainer = Palette.DarkOnSecondaryContainer,
    tertiary = Palette.DarkTertiary,
    tertiaryContainer = Palette.DarkTertiaryContainer,
    onTertiaryContainer = Palette.DarkOnTertiaryContainer,
    error = Palette.DarkError,
    errorContainer = Palette.DarkErrorContainer,
    background = Palette.DarkSurface,
    surface = Palette.DarkSurface,
    surfaceVariant = Palette.DarkSurfaceVariant,
    onSurface = Palette.DarkOnSurface,
    onSurfaceVariant = Palette.DarkOnSurfaceVariant,
    outline = Palette.DarkOutline,
    outlineVariant = Palette.DarkOutlineVariant,
    surfaceContainerLowest = Palette.DarkSurfaceLowest,
    surfaceContainerLow = Palette.DarkSurfaceLow,
    surfaceContainer = Palette.DarkSurfaceContainer,
    surfaceContainerHigh = Palette.DarkSurfaceHigh,
    surfaceContainerHighest = Palette.DarkSurfaceHighest
)

/** 壁纸主色 → 整套 M3 scheme（不做完整 HCT，够用且便宜）。 */
fun schemeFromSeed(seed: Color, dark: Boolean): ColorScheme {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(seed.toArgb(), hsl)
    val h = hsl[0]
    fun c(hue: Float, sat: Float, light: Float) = Color(
        ColorUtils.HSLToColor(floatArrayOf(((hue % 360f) + 360f) % 360f, sat.coerceIn(0f, 1f), light.coerceIn(0f, 1f)))
    )
    val base = if (dark) DarkScheme else LightScheme
    return base.copy(
        primary = c(h, 0.55f, if (dark) 0.80f else 0.40f),
        primaryContainer = c(h, 0.50f, if (dark) 0.28f else 0.90f),
        onPrimaryContainer = c(h, 0.50f, if (dark) 0.92f else 0.12f),
        secondary = c(h + 24f, 0.25f, if (dark) 0.78f else 0.42f),
        secondaryContainer = c(h + 24f, 0.22f, if (dark) 0.26f else 0.91f),
        tertiary = c(h + 60f, 0.35f, if (dark) 0.78f else 0.45f),
        tertiaryContainer = c(h + 60f, 0.35f, if (dark) 0.28f else 0.90f),
        surface = c(h, 0.12f, if (dark) 0.06f else 0.98f),
        surfaceContainerLow = c(h, 0.10f, if (dark) 0.09f else 0.96f),
        surfaceContainer = c(h, 0.10f, if (dark) 0.11f else 0.94f),
        surfaceContainerHigh = c(h, 0.10f, if (dark) 0.14f else 0.92f),
        surfaceContainerHighest = c(h, 0.10f, if (dark) 0.17f else 0.90f)
    )
}

@Composable
fun KexiTheme(settings: Settings, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = when (settings.themeMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val scheme = remember(settings.themeMode, settings.dynamicColor, settings.seedColor, dark) {
        when {
            settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            settings.dynamicColor && settings.seedColor != 0 -> schemeFromSeed(Color(settings.seedColor), dark)
            dark -> DarkScheme
            else -> LightScheme
        }
    }
    // 动效 / 震动开关：规范要求可单独关闭，这里同步给 GlassMotion 的时长 getter
    SideEffect {
        GlassMotion.animationsEnabled = settings.animeEnabled
        GlassMotion.hapticsEnabled = settings.hapticsEnabled
    }
    MaterialTheme(colorScheme = scheme, typography = KexiTypography, content = content)
}

/**
 * 按「背景实际亮度」选前景色。
 *
 * 不能盲用 `onSurface`：动态取色（Material You）下 `surfaceContainerHigh` 随系统壁纸变化，
 * 某些壁纸会把它推到偏浅的位置，而 `onSurface` 仍偏亮 —— 于是「浅底 + 浅字」看不清
 * （用户截图：周次下拉菜单、"+ 日程" 胶囊）。这里只按背景 luminance 选深/浅前景，
 * 与主题具体取值无关，任何动态色下都能保证对比度。
 */
fun contrastOn(bg: Color): Color =
    if (bg.luminance() > 0.5f) Color(0xFF1A1A1A) else Color(0xFFF5F5F5)

/** 课程类型 → 容器色（不给每种课高饱和色，保持玻璃统一感）。 */
@Composable
fun categoryColor(category: Int): Color = when (category) {
    0 -> MaterialTheme.colorScheme.primaryContainer
    1 -> MaterialTheme.colorScheme.secondaryContainer
    2 -> MaterialTheme.colorScheme.tertiaryContainer
    else -> Palette.SageLight
}

/**
 * 自动配色：**同一门课永远同一个颜色**。
 *
 * 原来 `colorArgb = 0`（「A 自动」）直接落到 [categoryColor]，而导入的课全是「必修」，
 * 于是整张课表一个色（实测 10 门课全同色，看不出哪门是哪门）。
 * 参考 cakeni/CourseSchedule 的 `colorIndex` 做法，这里用课名哈希在分类色附近做色相偏移：
 * 既能把课区分开，又不会跳出主题色系。
 */
@Composable
fun courseColor(category: Int, name: String): Color {
    val base = categoryColor(category)
    return remember(category, name, base) {
        if (name.isBlank()) return@remember base
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(base.toArgb(), hsv)
        val h = name.hashCode()
        hsv[0] = (hsv[0] + (((h % 7) + 7) % 7 - 3) * 10f + 360f) % 360f
        hsv[2] = (hsv[2] * (0.93f + (((h shr 5) % 13) / 100f))).coerceIn(0f, 1f)
        Color(android.graphics.Color.HSVToColor(hsv)).copy(alpha = base.alpha)
    }
}

/**
 * 固定色板版本（给 Canvas 用）。
 *
 * [categoryColor] 依赖 MaterialTheme，只能在 @Composable 里取；
 * 导出图片时在 Canvas 上画，必须有一个不依赖主题的版本。
 */
fun categoryColorArgb(category: Int): Int = when (category) {
    0 -> 0xFF7C6CF0.toInt()
    1 -> 0xFF4A90D9.toInt()
    2 -> 0xFF2FA8A0.toInt()
    else -> 0xFF5FA86B.toInt()
}

/** [courseColor] 的非 Composable 版本：导出图片时必须和屏幕上同一个色。 */
fun courseColorArgb(category: Int, name: String): Int {
    val base = categoryColorArgb(category)
    if (name.isBlank()) return base
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(base, hsv)
    val h = name.hashCode()
    hsv[0] = (hsv[0] + (((h % 7) + 7) % 7 - 3) * 10f + 360f) % 360f
    hsv[2] = (hsv[2] * (0.93f + (((h shr 5) % 13) / 100f))).coerceIn(0f, 1f)
    // 与 Compose 版 courseColor 保持一致：保留基色 alpha，否则导出图颜色与屏幕不同
    val argb = android.graphics.Color.HSVToColor(hsv)
    return (argb and 0x00FFFFFF) or (base and 0xFF000000.toInt())
}

@Composable
fun categoryAccent(category: Int): Color = when (category) {
    0 -> MaterialTheme.colorScheme.primary
    1 -> MaterialTheme.colorScheme.secondary
    2 -> MaterialTheme.colorScheme.tertiary
    else -> Palette.SageDeep
}
