@file:Suppress("ProduceStateDoesNotAssignValue", "RememberReturnType")

// 为什么抑制：
//  - ProduceStateDoesNotAssignValue：produceState 的 lambda 内确有 `value = ...`，
//    只是前面有 `if (size 无效) value = null else ...` 的提前返回分支，lint 读不到赋值语句。
//  - RememberReturnType：几个 remember 返回的是赋值表达式的结果，非 Unit。
//
// 本文件不含 RuntimeShader 调用，NewApi 守卫见 GlassPanel.kt / GlassStyle.kt。

package com.kexi.timetable.ui.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import com.kexi.timetable.R
import android.app.Application
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import com.kexi.timetable.data.prefs.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 根容器：铺一层预模糊壁纸，并把同一张位图通过 CompositionLocal 交给玻璃面板。
 *
 * **关掉液态玻璃时连壁纸一起撤掉**，退回实底 surface。
 * 之前只改面板不撤壁纸，看起来"开关没作用"——因为背景还是那张花壁纸。
 */
@Composable
fun GlassScaffold(
    settings: Settings,
    modifier: Modifier = Modifier,
    /** 主界面内容层：供子树里的玻璃面板做真折射；Dialog 拿不到，自然回落壁纸路径。 */
    contentBackdrop: BackdropLayer? = null,
    content: @Composable BoxScope.() -> Unit
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    // 自定义照片用独立档位：默认 0（原图直出），靠薄纱保证文字可读。
    // 之前不分档，照片走 25px 模糊 + 1/4 缩放放大，等于糊成一片。
    // 相册图：保留用户的三档（清晰 0 / 轻微 8 / 柔和 22），只叠一个很小的基础模糊，
    // 别再用 maxOf 把档位写死 —— 那样三档全是同一个值，「清晰度」等于失效。
    val radius = if (settings.wallpaperId == 3) {
        // 清晰档 = 0 = 原图直出；不加"基础模糊"，否则三档的差别被吃掉一半
        settings.customBlurRadiusPx
    } else {
        settings.blurRadiusPx.toInt()
    }
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val solid = MaterialTheme.colorScheme.surface

    // 相册壁纸要能读到 Context（解 URI），但不把 Context 存进单例 —— 只存 Application。
    val ctx = LocalContext.current
    remember(ctx) { BackdropCache.contextRef = ctx.applicationContext as Application }

    // 档位 / 壁纸 / 深浅切换时交叉淡入，而不是"啪"一下换掉（规范：参数过渡而非跳变）
    val key = Quadruple(settings.wallpaperId, radius, light, settings.wallpaperUri)
    // 壁纸**必须在后台线程生成**。
    //
    // 之前是在 composition 里同步调用 BackdropCache.get：全屏 1080×2400 位图
    // 分配 + 渐变绘制 + 缩放 + 3 轮 box blur，实测 128ms 和 208ms 两次，
    // 直接在主线程上卡掉 32 帧（`Skipped 32 frames`）。
    // 现在首帧先出纯色玻璃，壁纸算完再淡入 —— 观感上是「渐显」，不是「卡一下」。
    val backdropMeta by produceState<CachedBackdrop?>(null, key, size) {
        value = if (size.width <= 0 || size.height <= 0) {
            null
        } else {
            withContext(Dispatchers.Default) {
                BackdropCache.getDetailed(
                    key.a, size.width, size.height, key.b, key.c, key.d
                )
            }
        }
    }
    val image = backdropMeta?.image
    // 面板玻璃底：始终 24px 模糊（背景层可以清晰，玻璃背面必须虚）。
    val panelImage by produceState<ImageBitmap?>(null, key, size) {
        value = if (size.width <= 0 || size.height <= 0) {
            null
        } else {
            withContext(Dispatchers.Default) {
                BackdropCache.getPanel(key.a, size.width, size.height, key.c, key.d)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            // 兜底底色必须不透明：相册 URI 失效 / 壁纸还在解码时 image 为 null，
            // 之前这里填 Transparent，窗口就变成全透明，桌面图标会直接透出来。
            .background(solid)
            .onSizeChanged { size = it }
    ) {
        if (settings.glassEnabled) {
            Crossfade(
                targetState = image,
                animationSpec = tween(GlassMotion.SHEET_MS, easing = GlassMotion.Standard),
                label = "wallpaper"
            ) { img ->
                if (img != null) {
                    Image(
                        bitmap = img,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            // 底层是一整块液态玻璃：整屏一层均匀的玻璃厚度（不模糊壁纸），
            // 再叠一条顶部高光做玻璃边缘。薄纱会把照片糊成磨砂，所以不再按
            // 不做黑纱压暗 —— 可读性交给字体反色（按底层亮度）与大字号。
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.00f to Color.White.copy(alpha = 0.10f),
                            0.20f to Color.Transparent
                        )
                    )
            )
        }
        CompositionLocalProvider(
            LocalBackdrop provides if (settings.glassEnabled) image?.let { Backdrop(it, size, luminance = backdropMeta?.luminance ?: 0.5f) } else null
        ) {
            // 字体随底层颜色：壁纸亮 → 深字，壁纸暗 → 浅字。
            // 「可读性增强」只提高文字对比（更黑/更白），不给整块玻璃加磨砂。
            // 玻璃关闭时背景是纯色 surface，文字必须按 surface 亮度反色；
            // 否则会拿壁纸亮度去决定浅色字，白底上直接看不见。
            val bgLum = if (settings.glassEnabled) {
                backdropMeta?.luminance ?: solid.luminance()
            } else {
                solid.luminance()
            }
            val onLum = when (settings.readabilityLevel) { 0 -> if (bgLum > 0.5f) Color(0xFF16324A) else Color(0xFFF2F1F6); 2 -> if (bgLum > 0.5f) Color(0xFF000000) else Color(0xFFFFFFFF); else -> if (bgLum > 0.5f) Color(0xFF16324A) else Color(0xFFF2F1F6) }
            val onVar = if (bgLum > 0.5f) Color(0xFF44607A) else Color(0xFFD8E4F0)
            MaterialTheme(
                colorScheme = MaterialTheme.colorScheme.copy(
                    onBackground = onLum,
                    onSurface = onLum,
                    onSurfaceVariant = onVar,
                    outline = if (bgLum > 0.5f) Color(0x6616324A) else Color(0x66FFFFFF)
                )
            ) { content() }
        }
    }
}

/**
 * 在当前层级**重绘一遍壁纸**。
 *
 * 全屏 Sheet 用它来挡住下层页面：直接压半透明遮罩会让"课程表"和"设置"两套标题叠在一起，
 * 而重新画一遍壁纸既能挡住内容，又能保持"背景始终是同一张壁纸"的材质连续。
 */
@Composable
fun BackdropImage(modifier: Modifier = Modifier) {
    val backdrop = LocalBackdrop.current
    if (backdrop != null) {
        Box(modifier.fillMaxSize()) {
            Image(
                bitmap = backdrop.image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // 与主页完全一致：只留顶部高光，不叠整屏玻璃/纱（那会把设置页糊成磨砂）。
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.00f to Color.White.copy(alpha = 0.10f),
                            0.20f to Color.Transparent
                        )
                    )
            )
        }
    } else {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
    }
}

/** 四个字段的缓存 key（Compose 没有内置 Quadruple）。 */
private data class Quadruple<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

/** 噪点贴图：全局只 decode 一次。 */
internal object GlassAssets {
    @Volatile private var noise: Bitmap? = null

    fun noise(context: Context): Bitmap? {
        noise?.let { return it }
        return runCatching {
            BitmapFactory.decodeResource(context.resources, R.drawable.haze_noise)
        }.getOrNull()?.also { noise = it }
    }
}

/** 面板要用的画笔集合：组合期建一次，绘制期只改参数。 */
internal class PaintSet(
    val base: Paint,
    val body: Paint,

    val noise: Paint,
    val border: Paint,
    val rim: Paint,
    val dispersion: Paint
)

internal fun drawBorderAndHighlight(
    canvas: Canvas,
    w: Float,
    h: Float,
    r: Float,
    g: Float,
    light: Boolean,
    paints: PaintSet
) {
    // 边缘要「立」起来：一圈暗线定边界，紧贴内侧一圈亮线做镜面高光（specular）。
    // 只画一根均匀描边的玻璃，看起来就是一块贴纸——光在玻璃边缘是最亮的。
    val px = (w / 360f).coerceAtLeast(1f)
    paints.border.strokeWidth = 1f * px
    // 用户口径：不加阴影。浅色下原来这圈 `argb(60,30,26,46)` 深色描边在浅底上
    // 就是一道明显的暗边（会被读成投影）；现在浅色不再画外描边，只保留
    // [drawEdgeRim] 那圈纯白内高光。深色仍保留白描边 —— 那是亮边，不是阴影。
    if (!light) {
        paints.border.color = android.graphics.Color.argb((80 * g).toInt().coerceIn(0, 255), 255, 255, 255)
        if (g > 0.01f) canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, r, r, paints.border)
    }

    // 不再画 45° 斜向渐变高光：那条渐变从左上角起亮、到右下角消失，
    // 四个边缘的亮度天生就不相等 —— 上缘被提亮、右下角是零，
    // 与「四边一致」的目标正好相反。镜面高光交给 shader 的内圈高光
    // 和 [drawEdgeRim] 那一圈等亮的边线。
}

/**
 * 玻璃厚度：沿内缘画一圈**四边等亮**的高光。
 *
 * 旧实现叫「折射降级」，给上缘压深色内阴影、给底缘补亮带、左右不画 ——
 * 直接后果就是每个面板顶部一条与左右下缘明显不同的深色横带。
 *
 * 现在四个边同宽、同色、同透明度：玻璃的厚度靠"被光勾出一圈"来表达，
 * 而不是"上面暗、下面亮"。宽度跟 `refractionHeightPx` 走，
 * 于是「边缘折射 / 增强」两档仍有肉眼可见的厚度差别。
 */
internal fun drawEdgeRim(
    canvas: Canvas,
    w: Float,
    h: Float,
    r: Float,
    g: Float,
    style: GlassStyle,
    light: Boolean,
    paints: PaintSet
) {
    // 折射线宽度：档位越高，内圈越厚（0 档不画，交给外层判断）
    val rim = (style.refractionHeightPx / 12f).coerceIn(1.5f, 9f)
    val strength = (kotlin.math.abs(style.refractionAmount) / 1.25f).coerceIn(0.2f, 1f)
    // 「深度效果」原来只体现在上浅下深的纵向渐变上，那条渐变已经去掉
    // （它正是上缘偏暗的一半原因）。改由这圈内缘高光的强弱来承载：
    // 开 → 边缘更"立"，关 → 更平。四边一起变，不会重新造出单边色差。
    val depthScale = if (style.depth) 1f else 0.62f

    canvas.save()
    canvas.clipPath(android.graphics.Path().apply {
        addRoundRect(0f, 0f, w, h, r, r, android.graphics.Path.Direction.CW)
    })

    // 内圈亮线：浅色下用白，深色下用淡白。四边同一个值，不区分上下。
    paints.rim.color = if (light)
        android.graphics.Color.argb(
            (96 * strength * depthScale * g).toInt().coerceIn(0, 255), 255, 255, 255
        )
    else
        android.graphics.Color.argb(
            (84 * strength * depthScale * g).toInt().coerceIn(0, 255), 255, 255, 255
        )
    // 用描边画"一圈"：strokeWidth 双向扩展，画在 r - rim/2 处，
    // 正好压在内缘上，四个边与四个圆角都连续等亮。
    paints.rim.strokeWidth = rim
    val inset = rim / 2f
    canvas.drawRoundRect(inset, inset, w - inset, h - inset, r - inset, r - inset, paints.rim)

    canvas.restore()
}
