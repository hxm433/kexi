package com.kexi.timetable.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize

/**
 * 内容层（backdrop）。
 *
 * **液态玻璃的关键不是模糊，是折射。** 折射需要有结构的东西可折 ——
 * 文字、卡片、格子线被玻璃边缘压弯，才读得出"这是一块玻璃"；
 * 折射一张纯渐变壁纸，位移后还是渐变，肉眼零差异，只剩一层磨砂色。
 *
 * 所以玻璃必须采样**它下面真实的绘制内容**，而不是壁纸。
 * 做法（同 Kyant0/AndroidLiquidGlass 的 Backdrop 思路）：
 *
 *  1. 页面内容画进一个 [GraphicsLayer]（[Modifier.backdropSource]）；
 *  2. 玻璃绘制时把这一层 `drawLayer` 进来，并给 layer 挂
 *     `RenderEffect.createRuntimeShaderEffect(折射 shader)`（见 [GlassPanel]）。
 *
 * 这样 shader 里的 `content` 就是真实的页面像素，边缘才会出现透镜形变。
 *
 * 只在 API 33+（TIRAMISU）且设备支持 AGSL 时启用；低版本仍走壁纸位图那条老路，
 * 保证不崩、不白屏。
 */
/**
 * 全局内容层：主界面注册一次，所有玻璃面板（含 Dialog —— 它是独立 composition，
 * 拿不到 CompositionLocal）都从这里取。
 *
 * 这样才不会「一部分是真玻璃、一部分还是老材质」。
 */
object BackdropRegistry {
    @Volatile
    var current: BackdropLayer? = null
}

class BackdropLayer {
    internal var layer: GraphicsLayer? = null

    /** 内容层在 root 里的左上角：玻璃换算"自己在内容层的哪儿"要用。 */
    internal var position: Offset = Offset.Zero
    internal var size: IntSize = IntSize.Zero

    val isReady: Boolean
        get() = layer != null && size.width > 0 && size.height > 0

    /**
     * 内容层正在被录制/绘制中。
     *
     * 面板若**位于内容层内部**，它绘制时 `drawing == true`；此时再去采样内容层
     * 等于「采样自己」→ GraphicsLayer 自我引用 → **native crash**（历史事故：
     * 用户反馈「根本打不开，直接闪退」）。所以面板必须据此跳过内容折射，
     * 回落壁纸路径；内容层之外的面板（如悬浮导航）`drawing == false`，仍走真折射。
     */
    @Volatile
    internal var drawing: Boolean = false

    val enabled: Boolean
        get() = GlassCapability.shaderSupported && isReady
}

@Composable
fun rememberBackdropLayer(): BackdropLayer {
    val graphicsLayer = rememberGraphicsLayer()
    return remember(graphicsLayer) {
        BackdropLayer().also { it.layer = graphicsLayer }
    }
}

/**
 * 把这一坨内容同时"录制进 layer"和"画到屏幕上"。
 *
 * 不能只 record 不 draw —— 那样内容就消失了；也不能只 draw 不 record ——
 * 玻璃没有采样源。
 */
fun Modifier.backdropSource(backdrop: BackdropLayer): Modifier = this
    .onGloballyPositioned { backdrop.position = it.positionInRoot() }
    .drawWithContent {
        val layer = backdrop.layer
        if (layer == null || !GlassCapability.shaderSupported) {
            drawContent()
            return@drawWithContent
        }
        backdrop.size = IntSize(size.width.toInt(), size.height.toInt())
        // 记到局部变量：record 的 lambda 是 DrawScope，拿不到 ContentDrawScope 的标签
        val contentScope = this
        // 整个「录制 + 绘制」期间置位：落在内容层内部的面板据此跳过内容折射（防自我引用崩溃）
        backdrop.drawing = true
        try {
            layer.record { contentScope.drawContent() }
            // 正常画一遍（不要用 drawLayer）：layer 的边界就是内容边界，
            // 课程块稍微超出格子（拖动/圆角/阴影）就会被 layer 裁掉一块。
            drawContent()
        } finally {
            backdrop.drawing = false
        }
    }
