package com.kexi.timetable.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.kexi.timetable.R

/**
 * Lexend（可变字重）覆盖拉丁字符，中文自动回落系统黑体。
 * Playwrite 只用于空态装饰字。
 */
val Lexend = FontFamily(
    Font(R.font.lexend, FontWeight.Normal),
    Font(R.font.lexend, FontWeight.Medium),
    Font(R.font.lexend, FontWeight.SemiBold),
    Font(R.font.lexend, FontWeight.Bold)
)

val Playwrite = FontFamily(Font(R.font.playwrite, FontWeight.Normal))

private fun style(
    size: Int,
    lineHeight: Int,
    weight: FontWeight,
    spacing: Double = 0.0
) = TextStyle(
    fontFamily = Lexend,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = spacing.sp
)

val KexiTypography = Typography(
    displayLarge = style(57, 64, FontWeight.Normal, (-0.25)),
    headlineLarge = style(32, 40, FontWeight.Normal, (-0.4)),
    headlineMedium = style(28, 36, FontWeight.Normal, (-0.3)),
    headlineSmall = style(24, 32, FontWeight.Medium, (-0.2)),
    titleLarge = style(22, 28, FontWeight.Medium, (-0.2)),
    titleMedium = style(16, 24, FontWeight.Medium),
    titleSmall = style(14, 20, FontWeight.Medium),
    bodyLarge = style(16, 24, FontWeight.Normal),
    bodyMedium = style(14, 20, FontWeight.Normal),
    bodySmall = style(12, 16, FontWeight.Normal),
    labelLarge = style(14, 20, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 16, FontWeight.Medium)
)
