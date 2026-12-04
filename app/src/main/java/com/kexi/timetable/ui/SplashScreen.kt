package com.kexi.timetable.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.kexi.timetable.R
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle

private val SplashTop = Color(0xFF2A1F45)
private val SplashBottom = Color(0xFF123B33)
private val SplashGlow = Color(0xFF5B4A86)

/** 呼吸周期：1200ms 一个完整来回。 */
private const val BREATH_MS = 1200

/**
 * 启动动画。
 *
 * 不阻塞任何初始化：它只占住系统 Splash 退场后的那一帧，随后由 MainActivity 的
 * Crossfade 交接给 [KexiRoot]。
 *
 * 首帧没有 `LocalBackdrop`（内容层还没绘制），玻璃面板会由 [GlassPanel] 自身
 * 退化成纯色圆角板 —— 这是既有兜底，不在这里另写一套玻璃绘制逻辑。
 */
@Composable
fun SplashScreen(modifier: Modifier = Modifier) {
    val breathe = rememberInfiniteTransition(label = "splash")
    val glowAlpha by breathe.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            tween(BREATH_MS, easing = LinearEasing),
            RepeatMode.Reverse
        ),
        label = "glowAlpha"
    )
    val glowScale by breathe.animateFloat(
        initialValue = 1f,
        targetValue = 1.03f,
        animationSpec = infiniteRepeatable(
            tween(BREATH_MS, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "glowScale"
    )
    val cornerPx = with(LocalDensity.current) { 34.dp.toPx() }
    // splash 阶段用户主题（Settings）还没加载，用 M3 深色基线让玻璃主体保持暗色，
    // 避免默认浅色下 132dp 的面板在深色渐变上发白。
    MaterialTheme(colorScheme = darkColorScheme()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(SplashTop, SplashBottom)))
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(240.dp)
                    .graphicsLayer {
                        alpha = glowAlpha
                        scaleX = glowScale
                        scaleY = glowScale
                    }
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    SplashGlow.copy(alpha = 0.55f),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.minDimension / 2f
                            ),
                            radius = size.minDimension / 2f
                        )
                    }
            )
            GlassPanel(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(132.dp),
                style = GlassStyle(
                    enabled = true,
                    blurRadiusPx = 25f,
                    cornerRadiusPx = cornerPx
                )
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(84.dp)
                )
            }
        }
    }
}