package com.kexi.timetable.importer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream

/**
 * 图像预处理（对齐「下一节」的三步）：
 *
 * 1. **EXIF 纠向** —— 手机竖拍常带 90°/180°，不纠正等于白识别
 * 2. **平均亮度** —— 决定要不要二值化
 * 3. **Bradley 自适应二值化** —— 按局部窗口均值做阈值，抗不均匀光照
 *
 * 第 3 步只在亮度异常或首次识别结果太少时才用：对干净截图做二值化反而会掉字。
 */
object ImagePreprocessor {

    /** 长边上限：再大 OCR 也不会更准，只会更慢。 */
    private const val MAX_SIDE = 2200

    fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null

        val rotation = runCatching {
            val exif = ExifInterface(ByteArrayInputStream(bytes))
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)

        if (rotation != 0f) {
            val m = Matrix().apply { postRotate(rotation) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated != bmp) bmp.recycle()
            bmp = rotated
        }
        return bmp
    }

    /** 0..255 的平均亮度 */
    fun meanLuminance(src: Bitmap): Double {
        val w = src.width
        val h = src.height
        val step = (maxOf(w, h) / 240).coerceAtLeast(1)
        var sum = 0.0
        var n = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val c = src.getPixel(x, y)
                sum += (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000.0
                n++
                x += step
            }
            y += step
        }
        return if (n == 0) 128.0 else sum / n
    }

    /** 亮度是否异常（拍屏幕偏暗 / 逆光偏亮），异常才值得二值化。 */
    fun needsBinarize(lum: Double): Boolean = lum < 100.0 || lum > 210.0

    /**
     * Bradley 自适应阈值：用积分图算窗口均值，像素 < 均值×(1-t) 判黑。
     * 比全局阈值稳，拍歪、半边阴影也能出干净的黑白图。
     */
    fun bradleyBinarize(src: Bitmap, t: Double = 0.15): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return src

        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)

        val gray = IntArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            gray[i] = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }

        val stride = w + 1
        val integral = LongArray(stride * (h + 1))
        for (y in 1..h) {
            var rowSum = 0L
            val base = y * stride
            val prev = (y - 1) * stride
            val srcRow = (y - 1) * w
            for (x in 1..w) {
                rowSum += gray[srcRow + x - 1]
                integral[base + x] = integral[prev + x] + rowSum
            }
        }

        val half = (w / 16).coerceAtLeast(8)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val y1 = (y - half).coerceAtLeast(0)
            val y2 = (y + half).coerceAtMost(h - 1)
            val rowTop = y1 * stride
            val rowBottom = (y2 + 1) * stride
            for (x in 0 until w) {
                val x1 = (x - half).coerceAtLeast(0)
                val x2 = (x + half).coerceAtMost(w - 1)
                val sum = integral[rowBottom + x2 + 1] - integral[rowTop + x2 + 1] -
                    integral[rowBottom + x1] + integral[rowTop + x1]
                val count = ((x2 - x1 + 1) * (y2 - y1 + 1)).toDouble()
                val mean = sum / count
                out[y * w + x] = if (gray[y * w + x] < mean * (1.0 - t)) Color.BLACK else Color.WHITE
            }
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
    }
}
