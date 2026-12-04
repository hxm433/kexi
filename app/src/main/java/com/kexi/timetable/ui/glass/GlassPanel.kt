@file:Suppress("NewApi", "RememberReturnType")

// ── 为什么这里整体抑制 NewApi ─────────────────────────────────────────────
//
// 本文件所有 RuntimeShader / setFloatUniform / RenderEffect.createRuntimeShaderEffect
// 调用都需要 API 33+，而 minSdk 是 26。lint 报的 NewApi 全部是**误报**，证据链如下：
//
//   1. GlassCapability.shaderSupported 显式判断 SDK_INT < TIRAMISU → false（见 GlassStyle.kt）
//   2. useShader = glassOn && ... && GlassCapability.shaderSupported；shader / contentRefractionShader
//      在 !shaderSupported 时提前 return null
//   3. 使用点一律是 if (shader != null && ...) { ... }
//
// 即 API 26~32 上 shader 恒 null ⇒ 调用点不可达。lint 无法跨 remember lambda 追踪这个不变量；
// 一旦真的在 API<33 上执行到这些调用，GlassCapability 会先返回 false，不会走到这里 ——
// 这是「能力探测 + 使用点双重守卫」的标准写法。

package com.kexi.timetable.ui.glass

import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize

/**
 * 液态玻璃面板。
 *
 * 绘制顺序对齐 Flowmix：预模糊底图 → 镜片折射(+色散) → 玻璃基色 → 可读性遮罩 → 噪点 → 描边 → 边缘高光。
 *
 * **开关是真的**：`enabled` 从 1 动画到 0，底图 / 噪点 / 高光一起淡出，主体色补到不透明，
 * 最后落成一块实底卡片。420ms 连续插值，不是瞬间换色。
 */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    style: GlassStyle,
    /**
     * 内容层：给了就做**真折射**（采样下层真实内容），
     * 没给就退回壁纸位图（低版本 / 首帧兜底）。
     */
    contentBackdrop: BackdropLayer? = null,
    content: @Composable BoxScope.() -> Unit = {}
) {
    // Dialog 是独立 composition，取不到主界面通过 CompositionLocal 提供的 backdrop；
    // 一旦拿不到，下面 g 会动画到 0、`a` 变成 1，面板直接退化成不透明实体（白板）。
    // 这里回退到最近一次生成的壁纸，弹层才和背后的课表用同一张底图。
    val backdrop = LocalBackdrop.current
        ?: if (style.enabled) BackdropCache.latest() else null
    // 面板主体色**不跟随主题**：深色主题下取 surfaceContainer 会把玻璃压成
    // 一块深灰磨砂（用户反馈的「莫名黑磨砂」，设置页同样中招）。
    // 玻璃应接近无色 —— 透出壁纸，只保留边框与边缘高光；可读性交给文字反色。
    val bodyColor = Color(0xFFF6FAFF)
    val context = LocalContext.current
    val backdropLum = backdrop?.luminance ?: MaterialTheme.colorScheme.surface.luminance()
    val light = backdropLum > 0.5f
    // 透明度由用户设置；面板越透，底层越清晰（不做模糊）。
    val bodyAlpha = style.opacity.coerceIn(0f, 0.35f)
    var position by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val noise = remember { GlassAssets.noise(context) }
    // 0 = 纯色降级，1 = 完整玻璃。关掉时用 420ms 收回去，避免"啪"一下。
    val glassOn = style.enabled && backdrop != null
    val amount by animateFloatAsState(
        targetValue = if (glassOn) 1f else 0f,
        animationSpec = tween(GlassMotion.SHEET_MS, easing = GlassMotion.Emphasized),
        label = "glass"
    )
    // CompositionLocal 只能在可组合作用域里读（drawBehind 是 DrawScope，不能读）。
    val localContentBackdrop = LocalContentBackdrop.current
    val useShader = glassOn && style.refractionHeightPx > 0f && GlassCapability.shaderSupported
    // 诊断：一次性看清「玻璃面板实际走哪条路」——纯色 / 模糊壁纸 / 真折射。
    android.util.Log.i(
        "KexiGlass",
        "panel glassOn=$glassOn useShader=$useShader backdrop=${backdrop != null} " +
            "content=${contentBackdrop != null} blur=${style.blurRadiusPx} " +
            "refrH=${style.refractionHeightPx}"
    )
    // 真折射用的 shader：输入是内容层（GraphicsLayer），不是壁纸位图
    val contentRefractionShader = remember {
        if (!GlassCapability.shaderSupported) return@remember null
        runCatching { RuntimeShader(GlassShaders.LIQUID_GLASS) }.getOrNull()
    }

    // 壁纸兜底路径也用**同一个** LIQUID_GLASS：材质语言必须全局统一，
    // 否则就会出现「一部分真玻璃、一部分还是老磨砂」的分裂感。
    val shader = remember(useShader, backdrop?.image) {
        if (!useShader) return@remember null
        runCatching { RuntimeShader(GlassShaders.LIQUID_GLASS) }.getOrNull()
    }

    // 画笔在组合期建一次，drawBehind 里只改参数
    val paints = remember {
        PaintSet(
            base = Paint(Paint.ANTI_ALIAS_FLAG),
            body = Paint(Paint.ANTI_ALIAS_FLAG),

            noise = Paint(Paint.ANTI_ALIAS_FLAG),
            border = Paint(Paint.ANTI_ALIAS_FLAG).apply { setStyle(Paint.Style.STROKE) },
            rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { setStyle(Paint.Style.STROKE) },
            dispersion = Paint(Paint.ANTI_ALIAS_FLAG)
        )
    }

    val contentShader = remember(backdrop?.panelImage) {
        backdrop?.let {
            BitmapShader(
                (it.panelImage ?: it.image).asAndroidBitmap(),
                Shader.TileMode.CLAMP,
                Shader.TileMode.CLAMP
            )
        }
    }

    val colorFilter = remember(style.saturation, style.contrast) {
        val m = ColorMatrix()
        m.setSaturation(style.saturation)
        val c = style.contrast
        val t = (1f - c) * 127.5f
        m.postConcat(
            ColorMatrix(
                floatArrayOf(
                    c, 0f, 0f, 0f, t,
                    0f, c, 0f, 0f, t,
                    0f, 0f, c, 0f, t,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        ColorMatrixColorFilter(m)
    }

    Box(
        modifier = modifier
            .onSizeChanged { size = it }
            .onGloballyPositioned { position = it.positionInRoot() }
            .drawBehind {
                val w = this.size.width
                val h = this.size.height
                if (w <= 0f || h <= 0f) return@drawBehind
                val r = style.cornerRadiusPx.coerceIn(0f, minOf(w, h) / 2f)
                val canvas = drawContext.canvas.nativeCanvas
                val g = amount.coerceIn(0f, 1f)

                // ── 0) 不画投影、不做压暗 ──
                // 用户口径：液态玻璃不需要压暗，也不需要阴影。
                // 面板与背景之间只靠边框与内圈高光区分。

                // ── 1) 真折射：采样下层真实内容 ──
                // 这是「液态玻璃」和「磨砂涂层」的分界：
                // 折射壁纸（纯渐变）看不出位移，折射内容才会在边缘出现透镜形变。
                // 只认显式传入。全局回退（BackdropRegistry）会让 Dialog 也走 RenderEffect，
                // 在真机上直接 native crash（用户反馈：根本打不开，直接闪退）。
                // **只认显式传入**。曾尝试用 CompositionLocal 全局注入，结果几乎所有面板都拿到
                // 内容层，而内容层内部的面板会采样自己 → mumu/软件 GPU 上直接 native crash
                // （crash_dump64 + has died，runCatching 捕获不到）。
                // 现状：内容折射保留给「显式传入且不在内容层内」的调用点；其余走壁纸路径。
                val resolvedBackdrop = contentBackdrop
                // 内容层正在被录制时（说明本面板就在内容层里），采样自己会 native crash —— 跳过，
                // 回落壁纸路径。内容层之外的面板（如悬浮导航）drawing=false，仍走真折射。
                val contentLayer = resolvedBackdrop?.takeIf { it.enabled && !it.drawing }?.layer
                if (g > 0.01f && contentLayer != null && contentRefractionShader != null) {
                    val pageX = position.x - resolvedBackdrop.position.x
                    val pageY = position.y - resolvedBackdrop.position.y
                    contentRefractionShader.setFloatUniform("size", w, h)
                    // shader 的 coord 是内容层坐标，把玻璃中心对到 (0,0)：
                    // centeredCoord = (coord + offset) - halfSize，需要 offset = -page
                    contentRefractionShader.setFloatUniform("offset", -pageX, -pageY)
                    contentRefractionShader.setFloatUniform("cornerRadii", r, r, r, r)
                    // 折射强度必须**按面板尺寸缩放**：设置里存的是 1.0/1.25 这种档位系数，
                    // 直接当像素位移用只有 1px，肉眼完全看不出来（这就是「像涂层」的另一半原因）。
                    // iOS 的经验值：最大位移约为面板短边的 10%~13%。
                    val strength = kotlin.math.abs(style.refractionAmount)
                    val amountPx = -minOf(w, h) * 0.10f * strength
                    // 折射带不能超过短边的一半，否则整个面板都在弯，像软糖不像玻璃
                    val heightPx = minOf(style.refractionHeightPx, minOf(w, h) * 0.35f)
                    contentRefractionShader.setFloatUniform("refractionHeight", heightPx)
                    contentRefractionShader.setFloatUniform("refractionAmount", amountPx)
                    // 镜面高光：窄 rim + 双向光源，光轴取左上（iOS 也是左上打光）
                    contentRefractionShader.setFloatUniform(
                        "highlightWidth", (minOf(w, h) * 0.05f).coerceIn(3f, 18f)
                    )
                    contentRefractionShader.setFloatUniform(
                        "highlightIntensity",
                        if (style.depth) GlassSize.RIM_ALPHA else GlassSize.RIM_ALPHA * 0.64f
                    )
                    contentRefractionShader.setFloatUniform("lightAxis", -0.75f)
                    contentRefractionShader.setFloatUniform(
                        "chromaticAberration", if (style.dispersion) 1f else 0f
                    )
                    contentRefractionShader.setFloatUniform("depthEffect", if (style.depth) 1f else 0f)
                    // ⚠ 不用 RenderEffect：`createRuntimeShaderEffect` + `drawLayer`
                    // 在模拟器（SwiftShader / 软件 GPU）与部分厂商驱动上会 **native crash**
                    // （进程直接退出，runCatching 捕获不到 —— 已实测 crash_dump64 + has died）。
                    // 改为纯 Canvas 的「位移叠加」折射：内容层整体画一遍，再用两层微缩放
                    // 的内容叠加制造「边缘被压弯 + 色散」。全程只走 drawLayer，不碰 RenderEffect，
                    // 任何设备都不会崩；视觉上仍能看到边缘透镜与彩色描边。
                    val lensPath = androidx.compose.ui.graphics.Path().apply {
                        addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(r, r)))
                    }
                    clipPath(lensPath) {
                        // 内容放大约 3.5% 后绘制：玻璃像一块凸透镜，边缘内容向外偏移，
                        // 肉眼能看出「玻璃把内容压弯了」——这是「液态玻璃」与「半透明涂层」的分界。
                        // 只画一次（drawLayer 无 alpha 参数，多次叠加会互相覆盖），
                        // 亮度/可读性交给后面的白纱与对比度滤镜（本实现无压暗层）。
                        val cx = w / 2f
                        val cy = h / 2f
                        withTransform({
                            translate(-pageX, -pageY)
                            scale(1.035f, 1.035f, pivot = Offset(cx + pageX, cy + pageY))
                        }) { drawLayer(contentLayer) }
                    }
                } else if (g > 0.01f && backdrop != null) {
                    val paint = paints.base
                    paint.shader = null
                    // 对比度 / 饱和度：**两条路径都要挂**，之前只在无 shader 时挂，
                    // 所以有 shader 的机器上这两个选项怎么调都没反应
                    paint.colorFilter = colorFilter
                    if (shader != null && contentShader != null) {
                        contentShader.setLocalMatrix(Matrix().apply { setTranslate(-position.x, -position.y) })
                        shader.setInputShader("content", contentShader)
                        shader.setFloatUniform("size", w, h)
                        shader.setFloatUniform("offset", 0f, 0f)
                        shader.setFloatUniform("cornerRadii", r, r, r, r)
                        val strength2 = kotlin.math.abs(style.refractionAmount)
                        shader.setFloatUniform(
                            "refractionHeight",
                            minOf(style.refractionHeightPx, minOf(w, h) * 0.35f)
                        )
                        shader.setFloatUniform("refractionAmount", -minOf(w, h) * 0.10f * strength2)
                        shader.setFloatUniform("depthEffect", if (style.depth) 1f else 0f)
                        shader.setFloatUniform("chromaticAberration", if (style.dispersion) 1f else 0f)
                        shader.setFloatUniform(
                            "highlightWidth", (minOf(w, h) * 0.05f).coerceIn(3f, 18f)
                        )
                        shader.setFloatUniform(
                            "highlightIntensity",
                        if (style.depth) GlassSize.RIM_ALPHA else GlassSize.RIM_ALPHA * 0.64f
                        )
                        shader.setFloatUniform("lightAxis", -0.75f)
                        paint.shader = shader
                    } else {
                        val bs = BitmapShader(
                            (backdrop.panelImage ?: backdrop.image).asAndroidBitmap(),
                            Shader.TileMode.CLAMP, Shader.TileMode.CLAMP
                        )
                        bs.setLocalMatrix(Matrix().apply { setTranslate(-position.x, -position.y) })
                        paint.shader = bs
                    }
                    // 深色底图压到 64/255：面板主要由 body（深色）构成，
                    // 壁纸只作为极淡的折射层，否则会跟压暗过的背景对不上
                    // 面板不再重绘壁纸：重绘等于在背景上盖一层「膜」，用户读成磨砂。
                    // 透明玻璃只保留边框/高光/极淡 body，壁纸由背景层直接透出。
                    paint.alpha = 0
                    canvas.drawRoundRect(0f, 0f, w, h, r, r, paint)

                    // 边缘厚度不再在这里画：原来这里给上缘压一道深色内阴影、
                    // 底缘再补一条亮带，结果每个面板顶部都出现一条与左右下缘明显不同的
                    // 深色横带。现在统一挪到主体色之后画「四边一致的内圈高光」，见第 3.5 步。
                    // 「边缘色散」：底缘一条红、一条青，模拟色差。
                    // 必须要求 refractionHeightPx > 0：卡片显式关掉折射时（refractionHeightPx = 0）
                    // 这里的 band 会退化到 6f，于是每张卡片底下都多出一条**淡红色细线** ——
                    // 用户看着像渲染出了 bug。现在没有折射就没有色散。
                    if (style.dispersion && g > 0.5f && style.refractionHeightPx > 0f) {
                        val band = (style.refractionHeightPx / 5f).coerceIn(6f, 26f)
                        // 色散要能看见但只是一条冷色细边：太红会被当成「莫名其妙的红线」，
                        // 完全没有又失去玻璃的色散特征。这里只保留很窄的一条青边 + 极淡暖边。
                        paints.dispersion.color = android.graphics.Color.argb((9 * g).toInt(), 255, 150, 150)
                        canvas.drawRect(0f, h - band * 0.9f, w, h - band * 0.76f, paints.dispersion)
                        paints.dispersion.color = android.graphics.Color.argb((26 * g).toInt(), 150, 215, 245)
                        canvas.drawRect(0f, h - band * 0.62f, w, h - band * 0.46f, paints.dispersion)
                    }
                }

                // ── 2) 玻璃基色：规范 White @10%，浅色下压到 6% ──
                // 真玻璃**几乎不着色**：它的存在感来自折射、边缘高光和厚度，不是一层白漆。
    // 之前 0.18/0.26 的纯色填充，就是用户说的「一层纯色磨砂涂层」。
    // 深色下面板要"沉"：底图（未压暗的壁纸）透多了会被照片亮部照亮成浅灰。
    // 用户反馈「一个暗一个亮」就是背景被压暗、面板却还在透亮壁图。
    // 注意：这里**不再**做上浅下深的纵向渐变。原来 1.22 / 0.72 的上下差，
    // 让面板上缘天生比下缘暗一档，与「上边缘那道深色带」叠加之后更明显。
    // 玻璃的"厚度"改由上下左右完全一致的内圈高光表达（第 3.5 步），
    // 四个边缘同亮度，才不会读成"顶上糊了一层灰"。
    // 用户口径：液态玻璃**不压暗、不加白纱**。玻璃的"存在感"只来自折射与边缘高光，
    // 底色完全交给背后的壁纸/内容（可读性由字体反色承担）。
    // 之前这里 `coerceIn(0.02f, .5)` 强制至少 2% 白纱，再加 tint 6%/10% ——
    // 浅色下合计约 11% 白，就是用户看到的「磨砂 / 发灰」。
    val bodyAlpha = style.opacity.coerceIn(0f, 0.5f)
                // 关玻璃（g→0）时用实底，避免面板完全透明看不见内容
                val a = (bodyAlpha * g + 1f * (1f - g)).coerceIn(0f, 1f)
                val br = (bodyColor.red * 255).toInt()
                val bgc = (bodyColor.green * 255).toInt()
                val bb = (bodyColor.blue * 255).toInt()
                paints.body.shader = null
                paints.body.color = android.graphics.Color.argb((a * 255).toInt(), br, bgc, bb)
                // 主体色也过一遍对比度/饱和度：只改底图的话被主体压住，看不出差别
                paints.body.colorFilter = colorFilter
                canvas.drawRoundRect(0f, 0f, w, h, r, r, paints.body)

                // ── 4) 噪点（64px tile，overlay，5%）──
                if (noise != null && g > 0.01f) {
                    val np = paints.noise
                    if (np.shader == null) {
                        np.shader = BitmapShader(noise, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                            setLocalMatrix(Matrix().apply { setScale(2f, 2f) })
                        }
                    }
                    // 噪点就是磨砂颗粒感：透明玻璃不要它。
                    np.alpha = 0
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        np.blendMode = BlendMode.OVERLAY
                    }
                    canvas.save()
                    canvas.clipPath(android.graphics.Path().apply {
                        addRoundRect(0f, 0f, w, h, r, r, android.graphics.Path.Direction.CW)
                    })
                    canvas.drawRect(0f, 0f, w, h, np)
                    canvas.restore()
                }

                // ── 3.5) 边缘：一圈等亮的内高光 + 一圈外描边 ──
                // 这是原来 `drawFakeRefraction` 的位置。旧实现只给上缘压一道深色内阴影、
                // 给底缘补一条亮带，左右不画 —— 于是每个面板顶上都是一条
                // 与左右下缘明显不同的深色横带（用户截图里的那道）。
                // 玻璃的厚度感本来就应该来自「四周被光勾出一圈」，
                // 现在四个边同一个颜色、同一个宽度，上缘不再单独加深。
                if (style.refractionHeightPx > 0f) {
                    drawEdgeRim(canvas, w, h, r, g, style, light, paints)
                }
                drawBorderAndHighlight(canvas, w, h, r, g, light, paints)
            },
        content = {
            // 字体随面板实际呈现的底色：透出的壁纸 × (1-主体alpha) + 近白主体 × alpha。
            // 「可读性增强」只改文字与背景的区分，不再给面板叠磨砂。
            val bodyLum = bodyColor.luminance()
            val panelLum = backdropLum * (1f - bodyAlpha) + bodyLum * bodyAlpha
            val panelLight = panelLum > 0.5f
            MaterialTheme(
                colorScheme = MaterialTheme.colorScheme.copy(
                    onSurface = when { style.readability >= 0.9f -> if (panelLight) Color(0xFF000000) else Color(0xFFFFFFFF); style.readability <= 0.1f -> if (panelLight) Color(0xFF16324A) else Color(0xFFF2F1F6); panelLight -> Color(0xFF16324A); else -> Color(0xFFF2F1F6) },
                    onSurfaceVariant = if (panelLight) Color(0xFF44607A) else Color(0xFFD8E4F0)
                )
            ) { content() }
        }
    )
}
