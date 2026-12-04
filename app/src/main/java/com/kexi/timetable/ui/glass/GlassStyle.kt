@file:Suppress("NewApi")

package com.kexi.timetable.ui.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.kexi.timetable.data.prefs.Settings

/** 玻璃参数：全部来自用户可见的 8 项设置。 */
data class GlassStyle(
    val enabled: Boolean = true,
    val blurRadiusPx: Float = GlassSize.BLUR_DEFAULT,
    val refractionHeightPx: Float = 60f,
    val refractionAmount: Float = -1f,
    val dispersion: Boolean = true,
    val depth: Boolean = true,
    val readability: Float = 0.5f,
    val contrast: Float = 1.1f,
    val saturation: Float = 1.1f,
    val cornerRadiusPx: Float = 40f,
    val tint: Color = Color(0x1AFFFFFF),
    /**
     * 面板不透明度：0 完全透明，上限 0.35。
     *
     * 用户口径：**不压暗、不加白纱**。玻璃的存在感来自折射与边缘高光，不是一层底色。
     * 任何非零值都会在浅底上表现为「磨砂发灰」或压暗，所以默认固定为 0。
     */
    val opacity: Float = 0f
)

/** 圆角取设置里的值（dp → px 由面板自己按密度换算太麻烦，这里用 dp 数当 px 基数）。 */
fun Settings.toGlassStyle(cornerRadiusPx: Float = cornerRadius.toFloat() * 2f) = GlassStyle(
    enabled = glassEnabled,
    blurRadiusPx = blurRadiusPx,
    refractionHeightPx = refractionHeightPx,
    refractionAmount = refractionAmount,
    dispersion = aberration,
    depth = depth,
    readability = readability,
    contrast = contrast,
    saturation = saturation,
    cornerRadiusPx = cornerRadiusPx,
    // 用户口径：所有档位都不加白纱（含「更实」档）。透明度/模糊只影响壁纸与折射感。
    opacity = 0f
)

data class Backdrop(
    val image: ImageBitmap,
    val size: IntSize,
    /**
     * 面板玻璃底：固定中等模糊。
     *
     * 背景层（整块玻璃）保持用户选定的清晰度；玻璃面板的"背面"必须是虚的，
     * 否则透过面板看到的是清晰壁纸，只会读成「一层半透明色」。
     */
    val panelImage: ImageBitmap = image,
    /** 壁纸原始亮度：面板内文字反色与边框明暗都按它判断。 */
    val luminance: Float = 0.5f
)

val LocalBackdrop = compositionLocalOf<Backdrop?> { null }

/**
 * 主界面的「内容层」= 真实页面像素，玻璃面板用它做**真折射**。
 *
 * 为什么是 CompositionLocal 而不是 [BackdropRegistry]：
 * Dialog 是独立 composition / 独立 window，拿不到这里的值 → 自动回落壁纸路径，
 * 不会像 registry 那样把 RenderEffect 挂到 Dialog 的图层上导致 native crash（历史事故）。
 * 而主界面子树里的卡片、Sheet、悬浮导航都能拿到，材质才统一。
 */
val LocalContentBackdrop = compositionLocalOf<BackdropLayer?> { null }

/** 一次性探测 RuntimeShader 是否可用（模拟器 SwiftShader 上经常不可用）。 */
object GlassCapability {
    val shaderSupported: Boolean by lazy {
        // AGSL 在 MuMu / SwiftShader 上「构造成功但渲染输出纯色」：面板会退化成
        // 一层带颜色的半透，看不到壁纸的模糊与折射；内容折射还会 native crash。
        // 统一走预模糊壁纸位图（BitmapShader）路径 —— 这条路径只做裁切绘制，
        // 不采样 GraphicsLayer，任何设备都能看到真实的玻璃模糊与边缘高光。
        val ok = false
        // 诊断（一眼看清走了哪条渲染路径）：mumu/SwiftShader 上 AGSL 经常不可用，
        // 一旦不可用就只能走「模糊壁纸 + 边框」降级，观感与真玻璃差距很大。
        android.util.Log.i("KexiGlass", "capability shaderSupported=$ok sdk=${Build.VERSION.SDK_INT}")
        ok
    }
}