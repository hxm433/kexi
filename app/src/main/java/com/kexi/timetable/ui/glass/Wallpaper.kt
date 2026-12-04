package com.kexi.timetable.ui.glass

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import java.util.concurrent.ConcurrentHashMap

/**
 * 壁纸与预模糊。
 *
 * 关键判断：不做实时 backdrop blur——`RuntimeShader` 的 `uniform shader content`
 * 接不了 RenderEffect 链的输出。所以按 Flowmix 的做法，把**壁纸位图**预模糊后当 shader 输入。
 */
object Wallpapers {

    /** 玻璃面板的固定模糊半径（px）。与用户背景清晰度无关。 */
    private const val PANEL_BLUR_PX = 24

    /** 内置 3 套程序化渐变，不占包体、横竖屏各自渲染。 */
    fun create(variant: Int, w: Int, h: Int, light: Boolean = false): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val base = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w * 0.35f, h.toFloat(),
                // 浅色底不能太白：太白的话玻璃面板透过去还是一片白，看着像纯色
                if (light) intArrayOf(0xFFE9E2F8.toInt(), 0xFFD8E9F2.toInt())
                else intArrayOf(0xFF2A2140.toInt(), 0xFF0B0910.toInt()),
                null, Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), base)

        fun blob(cx: Float, cy: Float, r: Float, color: Int) {
            // 浅色主题下把色斑压淡，否则深底色的高饱和斑块会把深色文字吞掉
            // 深色也把色斑压到 53%，否则模糊后整屏都是浓色块，文字压不住
            val tint = if (light) (color and 0x00FFFFFF) or (0x5E shl 24)
            else (color and 0x00FFFFFF) or (0x88 shl 24)
            val p = Paint().apply {
                shader = RadialGradient(
                    cx, cy, r,
                    intArrayOf(tint, Color.TRANSPARENT),
                    floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
                )
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        }

        when (variant) {
            1 -> { // 暖霞
                blob(w * 0.18f, h * 0.12f, w * 0.95f, 0xCCB3261E.toInt())
                blob(w * 0.92f, h * 0.30f, w * 0.85f, 0xBBEFB8C8.toInt())
                blob(w * 0.45f, h * 0.92f, w * 0.90f, 0xAA7D5260.toInt())
            }
            2 -> { // 苔原
                blob(w * 0.15f, h * 0.10f, w * 0.90f, 0xCC697769.toInt())
                blob(w * 0.88f, h * 0.38f, w * 0.80f, 0xBB9DAC9D.toInt())
                blob(w * 0.35f, h * 0.95f, w * 0.85f, 0xAA4A4458.toInt())
            }
            else -> { // 极夜（默认，对齐样机）
                blob(w * 0.20f, h * 0.14f, w * 0.95f, 0xCC6750A4.toInt())
                blob(w * 0.92f, h * 0.40f, w * 0.85f, 0xBB3D5AFE.toInt())
                blob(w * 0.42f, h * 0.94f, w * 0.90f, 0xAA00BFA5.toInt())
            }
        }
        return bmp
    }

    /**
     * 从相册图片生成壁纸：按屏幕尺寸降采样 + 居中裁切 + 同样的模糊。
     *
     * 不直接放大原图（几千万像素的照片会 OOM），也不做锐化 —— 壁纸只负责"氛围"，
     * 细节越少，压在玻璃上的文字越清楚。
     */
    /**
     * 内置照片底图：相册 URI 失效（重装 / 权限丢失）时的兜底。
     *
     * 渐变底图上看不出模糊与折射（物理上没有可折的结构），玻璃就只剩「一层半透色」。
     * 用一张打包照片兜底，保证任何设备上玻璃材质都能被看见。
     */
    fun fromRes(context: Context, resId: Int, w: Int, h: Int): Bitmap? {
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, resId, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            var sample = 1
            while (opts.outWidth / (sample * 2) >= w || opts.outHeight / (sample * 2) >= h) sample *= 2
            sample = (sample / 2).coerceAtLeast(1)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val src = BitmapFactory.decodeResource(context.resources, resId, decodeOpts) ?: return null
            val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
            val sw = (src.width * scale).toInt()
            val sh = (src.height * scale).toInt()
            val scaled = Bitmap.createScaledBitmap(src, sw, sh, true)
            val x = ((sw - w) / 2).coerceAtLeast(0)
            val y = ((sh - h) / 2).coerceAtLeast(0)
            val cropped = Bitmap.createBitmap(scaled, x, y, minOf(w, sw), minOf(h, sh))
            if (scaled !== cropped) scaled.recycle()
            if (src !== scaled) src.recycle()
            cropped
        }.getOrNull()
    }

    fun fromUri(context: Context, uri: String, w: Int, h: Int): Bitmap? {
        return runCatching {
            val u = Uri.parse(uri)
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(u)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

            // 用 `||`：只要有一个维度还够大就继续降。
            // 用 `&&` 的话竖图（4000×3000 对 1080×2400）永远不降采样，解码要 48MB。
            var sample = 1
            while (opts.outWidth / (sample * 2) >= w || opts.outHeight / (sample * 2) >= h) sample *= 2
            // 别降过头：至少保留屏幕尺寸，否则放大回去会糊
            sample = (sample / 2).coerceAtLeast(1)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val src = context.contentResolver.openInputStream(u)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            // 居中裁切到屏幕比例
            val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
            val sw = (src.width * scale).toInt()
            val sh = (src.height * scale).toInt()
            val scaled = Bitmap.createScaledBitmap(src, sw, sh, true)
            val x = ((sw - w) / 2).coerceAtLeast(0)
            val y = ((sh - h) / 2).coerceAtLeast(0)
            val cropped = Bitmap.createBitmap(scaled, x, y, minOf(w, sw), minOf(h, sh))
            if (scaled !== cropped) scaled.recycle()
            if (src !== scaled) src.recycle()
            cropped
        }.getOrNull()
    }

    /** 降采样 + 三次 box blur ≈ 高斯；5/25/50px 三档。 */
    fun blurred(src: Bitmap, radiusPx: Int): Bitmap {
        if (radiusPx <= 0) return src
        // 半径很小时不要缩到 1/4 —— 放大回去的损失比模糊本身还明显
        val scale = if (radiusPx <= 10) 2 else 4
        val w = max(1, src.width / scale)
        val h = max(1, src.height / scale)
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        val r = max(1, radiusPx / scale)
        repeat(3) {
            boxPass(px, tmp, w, h, r, horizontal = true)
            boxPass(tmp, px, w, h, r, horizontal = false)
        }
        small.setPixels(px, 0, w, 0, 0, w, h)
        val out = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        if (small !== out) small.recycle()
        return out
    }

    private fun boxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val div = 2 * r + 1
        if (horizontal) {
            for (y in 0 until h) {
                val row = y * w
                var a = 0; var rr = 0; var gg = 0; var bb = 0
                for (i in -r..r) {
                    val c = src[row + i.coerceIn(0, w - 1)]
                    a += c ushr 24; rr += (c shr 16) and 0xFF; gg += (c shr 8) and 0xFF; bb += c and 0xFF
                }
                for (x in 0 until w) {
                    dst[row + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((gg / div) shl 8) or (bb / div)
                    val outC = src[row + (x - r).coerceIn(0, w - 1)]
                    val inC = src[row + (x + r + 1).coerceIn(0, w - 1)]
                    a += (inC ushr 24) - (outC ushr 24)
                    rr += ((inC shr 16) and 0xFF) - ((outC shr 16) and 0xFF)
                    gg += ((inC shr 8) and 0xFF) - ((outC shr 8) and 0xFF)
                    bb += (inC and 0xFF) - (outC and 0xFF)
                }
            }
        } else {
            for (x in 0 until w) {
                var a = 0; var rr = 0; var gg = 0; var bb = 0
                for (i in -r..r) {
                    val c = src[i.coerceIn(0, h - 1) * w + x]
                    a += c ushr 24; rr += (c shr 16) and 0xFF; gg += (c shr 8) and 0xFF; bb += c and 0xFF
                }
                for (y in 0 until h) {
                    dst[y * w + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((gg / div) shl 8) or (bb / div)
                    val outC = src[(y - r).coerceIn(0, h - 1) * w + x]
                    val inC = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                    a += (inC ushr 24) - (outC ushr 24)
                    rr += ((inC shr 16) and 0xFF) - ((outC shr 16) and 0xFF)
                    gg += ((inC shr 8) and 0xFF) - ((outC shr 8) and 0xFF)
                    bb += (inC and 0xFF) - (outC and 0xFF)
                }
            }
        }
    }
}

/**
 * 进程级缓存：壁纸 / 尺寸 / 档位变了才重算。
 *
 * 容量只留 3 张 —— 一张 1080×2400 的 ARGB_8888 约 10MB，
 * 原来按「条目数」限 8，实际可能占到 80MB，转屏几次就会 OOM。
 */
/** 壁纸位图 + 它的平均亮度（玻璃面板靠这个决定压多重的纱）。 */
data class CachedBackdrop(val image: ImageBitmap, val luminance: Float)

object BackdropCache {

    private const val MAX_ENTRIES = 3
    private val cache = LruCache<String, ImageBitmap>(MAX_ENTRIES)
    // 生成已经挪到后台线程，读写在多个线程间发生 —— 用并发容器，别用 HashMap
    private val lumCache = ConcurrentHashMap<String, Float>()

    /**
     * @param customUri 相册图片（`wallpaperId == 3` 时生效）。key 里带上 uri，
     *                  换图就会重新生成，不会拿旧缓存。
     */
    /** 最近一次生成的壁纸：Dialog 内没有 CompositionLocal 时靠它兜底。 */
    @Volatile
    private var latestImage: ImageBitmap? = null

    @Volatile
    private var latestSize: IntSize = IntSize.Zero

    @Volatile
    private var latestBackdrop: CachedBackdrop? = null

    /** 上一张壁纸：切换时给交叉淡入当底图，避免背景"硬切"。 */
    @Volatile
    var previous: CachedBackdrop? = null
        private set

    fun latest(): Backdrop? = latestImage?.let { Backdrop(it, latestSize) }

    /** 最近一次生成的壁纸（含亮度），供需要元信息的入口（如交叉淡入）使用。 */
    fun latestCached(): CachedBackdrop? = latestBackdrop


    /** 替换 latest / previous 的唯一入口：旧图只在目标图真的换了时才留作过渡底图。 */
    private fun publish(backdrop: CachedBackdrop) {
        val old = latestBackdrop
        if (old != null && old.image !== backdrop.image) previous = old
        latestBackdrop = backdrop
        latestImage = backdrop.image
        latestSize = IntSize(backdrop.image.width, backdrop.image.height)
    }

    fun get(
        variant: Int,
        w: Int,
        h: Int,
        blurRadiusPx: Int,
        light: Boolean = false,
        customUri: String? = null
    ): ImageBitmap = getDetailed(variant, w, h, blurRadiusPx, light, customUri).image

    /**
     * 同 [get]，但额外返回壁纸平均亮度。
     *
     * 亮度用来做**自适应薄纱**：壁纸和面板底色的亮度差越大，文字越难读，
     * 纱就压得越重。之前只按「清晰度档位」固定压纱，壁纸换一张亮的不够、
     * 换一张暗的又压过头 —— 参考 Kyant0/AndroidLiquidGlass 的 adaptive luminance。
     */
    /** 面板玻璃底：固定 24px 模糊，与「背景清晰度」档位解耦。 */
    fun getPanel(variant: Int, w: Int, h: Int, light: Boolean, customUri: String?): ImageBitmap =
        getDetailed(variant, w, h, 24, light, customUri).image

    fun getDetailed(
        variant: Int,
        w: Int,
        h: Int,
        blurRadiusPx: Int,
        light: Boolean = false,
        customUri: String? = null
    ): CachedBackdrop {
        val key = "$variant-$w-$h-$blurRadiusPx-$light-${customUri?.hashCode() ?: 0}"
        cache.get(key)?.let { img ->
            val cached = CachedBackdrop(img, lumCache[key] ?: 0.5f)
            publish(cached)
            return cached
        }

        val ctx = contextRef
        val base: Bitmap = if (variant == 3 && ctx != null) {
            // 相册 URI 失效时不能退回渐变：渐变上没有可折的结构，玻璃会退化成
            // 「一层带颜色的半透」。用打包照片兜底，保证玻璃材质始终可被看见。
            Wallpapers.fromUri(ctx, customUri ?: "", w, h)
                ?: Wallpapers.fromRes(ctx, com.kexi.timetable.R.drawable.glass_photo, w, h)
                ?: Wallpapers.create(0, w, h, light)
        } else {
            Wallpapers.create(variant, w, h, light)
        }
        val blurred = Wallpapers.blurred(base, blurRadiusPx)
        // 亮度按**实际绘制**的模糊图算：不再对极亮壁纸做压暗。
        // 压暗会让「看到的亮度」与「判字用的亮度」不一致 —— 深字叠在暗底上，
        // 正是用户反馈「字体完全看不清」的直接原因之一，也违反「不得压暗」口径。
        val lum = averageLuminance(blurred)
        val img = blurred.asImageBitmap()
        cache.put(key, img)
        lumCache[key] = lum
        publish(CachedBackdrop(img, lum))
        if (blurred !== base) base.recycle()
        return CachedBackdrop(img, lum)
    }

    /**
     * 平均亮度（0..1）。隔行采样 —— 整屏 1080×2400 逐像素算要十几毫秒，
     * 而这里只是用来选一档薄纱，16×16 的采样密度完全够。
     */
    private fun averageLuminance(bmp: Bitmap): Float {
        val stepX = (bmp.width / 24).coerceAtLeast(1)
        val stepY = (bmp.height / 24).coerceAtLeast(1)
        var sum = 0.0
        var n = 0
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val c = bmp.getPixel(x, y)
                // Rec.709 亮度，和 Compose 的 Color.luminance() 同一套系数
                sum += 0.2126 * ((c shr 16) and 0xFF) / 255.0 +
                    0.7152 * ((c shr 8) and 0xFF) / 255.0 +
                    0.0722 * (c and 0xFF) / 255.0
                n++
                x += stepX
            }
            y += stepY
        }
        return if (n == 0) 0.5f else (sum / n).toFloat()
    }

    /**
     * 解相册壁纸 URI 用的 Context，由 `GlassScaffold` 每次设置。
     *
     * 类型定为 `Application` 而不是 `Context`：这是单例里的静态字段，
     * 一旦有人误传 Activity，就是一条 Activity 泄漏链（这个字段永不置空）。
     * 用 `Application` 让编译器替我们拦住这种写法 —— lint 的 StaticFieldLeak
     * 只认「类型里出现了 Context」，不认 applicationContext 的语义，所以一直报。
     */
    @Volatile
    var contextRef: Application? = null

    fun evict() {
        cache.evictAll()
        lumCache.clear()
    }

    /** 转屏 / 换壁纸前调用：整屏位图先释放，别等 GC。 */
    fun clear() {
        evict()
    }
}
