package com.kexi.timetable.ui.glass

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 壁纸切换的交叉淡入状态：先画 [previous]，再按 [progress] 叠加 [target]。
 *
 * 这是**可选**入口 —— 现有 `GlassScaffold` 已经用 `Crossfade` 做过渡，不改它的调用点。
 * 需要自己绘制背景的入口（Sheet / Dialog 重绘壁纸）可以这样接入：
 *
 * ```kotlin
 * val state = rememberBackdropCrossfadeState(BackdropCache.latestCached())
 * Box(Modifier.fillMaxSize().backdropCrossfade(state)) { content() }
 * ```
 */
data class BackdropCrossfadeState(
    val previous: ImageBitmap?,
    val target: ImageBitmap?,
    val progress: Float
)

/**
 * 兼容旧绘制路径的入口：返回当前目标位图。
 *
 * 只接受一张 `ImageBitmap` 的调用方拿到的始终是最新图；要看到过渡效果请配用
 * [rememberBackdropCrossfadeState] + [backdropCrossfade]。
 */
@Composable
fun rememberBackdropCrossfade(
    target: CachedBackdrop?,
    durationMs: Int = 260
): ImageBitmap? = rememberBackdropCrossfadeState(target, durationMs).target

/**
 * 生成 0→1 的过渡进度：`previous` 为空时直接给 1（首帧不闪），否则从 0 淡入。
 *
 * `animateFloatAsState` 内部的 Animatable 不随参数重置，所以用 `key(previous)` 在
 * 底图变化时重建动画组，避免复用已到 1 的状态导致新图"啪"地出现。
 */
@Composable
fun rememberBackdropCrossfadeState(
    target: CachedBackdrop?,
    durationMs: Int = 260
): BackdropCrossfadeState {
    val targetImage = target?.image
    // 同一张图重复生成不能自己跟自己过渡
    val previous = remember(targetImage) {
        targetImage?.let { t -> BackdropCache.previous?.image?.takeIf { it !== t } }
    }
    var progress by remember(previous) {
        mutableStateOf(if (previous == null) 1f else 0f)
    }
    if (previous != null) {
        key(previous) {
            var started by remember { mutableStateOf(false) }
            val animated by animateFloatAsState(
                targetValue = if (started) 1f else 0f,
                animationSpec = tween(durationMs.coerceAtLeast(0), easing = LinearEasing),
                label = "backdropCrossfade"
            )
            LaunchedEffect(Unit) { started = true }
            SideEffect { progress = animated }
        }
    }
    return BackdropCrossfadeState(previous, targetImage, progress)
}

/** 按 `ContentScale.Crop` 的等比规则铺满当前绘制区域。 */
private fun DrawScope.drawCover(image: ImageBitmap, alpha: Float) {
    if (image.width <= 0 || image.height <= 0) return
    val scale = max(size.width / image.width, size.height / image.height)
    val w = image.width * scale
    val h = image.height * scale
    drawImage(
        image = image,
        dstOffset = IntOffset(
            ((size.width - w) / 2f).roundToInt(),
            ((size.height - h) / 2f).roundToInt()
        ),
        dstSize = IntSize(w.roundToInt(), h.roundToInt()),
        alpha = alpha
    )
}

/** 在给定区域先画底图、再按进度叠加目标图。 */
fun DrawScope.drawBackdropCrossfade(state: BackdropCrossfadeState) {
    val target = state.target ?: return
    val previous = state.previous
    if (previous == null || state.progress >= 1f) {
        drawCover(target, 1f)
    } else {
        drawCover(previous, 1f)
        drawCover(target, state.progress)
    }
}

/**
 * 把交叉淡入画在内容下方（替代原来单独的 `Image` 背景层）。
 *
 * 不需要过渡时（`previous == null`）行为与直接画目标图等价。
 */
fun Modifier.backdropCrossfade(state: BackdropCrossfadeState): Modifier = drawWithContent {
    drawBackdropCrossfade(state)
    drawContent()
}