package com.kexi.timetable.importer.stitch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 截图拼接的重叠估计。
 *
 * 这里只走纯 JVM 路径：像素用 IntArray 直接合成，不碰 Bitmap / Android 框架。
 * 关键约束是「宁可不拼，不可拼错」，所以三个用例分别钉死：
 * 真重叠要认出来、无重叠必须返回 0、纯白图之间绝不能产生重叠。
 */
class ScreenshotStitcherTest {

    private fun argb(gray: Int): Int = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray

    private fun pixels(width: Int, height: Int, f: (x: Int, y: Int) -> Int): IntArray {
        val out = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) out[y * width + x] = argb(f(x, y))
        }
        return out
    }

    /**
     * 有纹理的渐变：行均值随 y 每行变 3 级灰度（精调能定死位置），
     * 行内锯齿相位每 40 行重复一次（dHash 粗筛能筛出候选）。
     */
    private fun textured(x: Int, y: Int): Int = (y * 3 + (x * 13 + y) % 40) % 256

    private fun profile(px: IntArray, width: Int, height: Int) =
        ScreenshotStitcher.profile(px, width, height)

    @Test
    fun `后一张头部与前一张尾部重叠 60 行时返回 60`() {
        val width = 64
        val aHeight = 200
        val a = pixels(width, aHeight) { x, y -> textured(x, y) }

        // B 的前 60 行逐像素复制 A 的第 140..199 行，之后换成完全不同的内容
        val overlap = 60
        val bHeight = 120
        val b = IntArray(width * bHeight)
        for (y in 0 until overlap) {
            System.arraycopy(a, (aHeight - overlap + y) * width, b, y * width, width)
        }
        for (y in overlap until bHeight) {
            for (x in 0 until width) b[y * width + x] = argb(textured(x, y + 500))
        }

        val n = ScreenshotStitcher.estimateOverlap(
            profile(a, width, aHeight),
            profile(b, width, bHeight)
        )
        assertTrue("实际重叠=$n，期望约 60", n in 58..62)
    }

    @Test
    fun `完全无重叠返回 0`() {
        val width = 64
        val a = pixels(width, 200) { x, y -> textured(x, y) }
        // 反相纹理：行内是递减的，dHash 与 A 完全相反，粗筛就过不了
        val b = pixels(width, 120) { x, y -> 235 - textured(x, y) }

        val n = ScreenshotStitcher.estimateOverlap(
            profile(a, width, 200),
            profile(b, width, 120)
        )
        assertEquals(0, n)
    }

    @Test
    fun `纯白图与纯白图返回 0`() {
        val width = 64
        val a = IntArray(width * 200) { argb(255) }
        val b = IntArray(width * 100) { argb(255) }

        // 空白区没有任何信息量：对上了也不能当重叠，否则会把真实内容整段裁掉
        val n = ScreenshotStitcher.estimateOverlap(
            profile(a, width, 200),
            profile(b, width, 100)
        )
        assertEquals(0, n)
    }

    /**
     * 按归一化列位置 [0,1] 生成的纹理，模拟「同一图案被不同宽度设备截成两张图」。
     *
     * 固定采样点数后，两张图在相同相对列上取到相同灰度，因此行签名可跨宽度直接比对；
     * 用绝对像素 x 生成图案反而会让宽度不同时相位错开，测不到真正想验证的能力。
     */
    private fun patternAt(u: Double, y: Int): Int {
        val xe = (u * 63).toInt()
        return (y * 3 + (xe * 13 + y) % 40) % 256
    }

    private fun pixelsNormalized(width: Int, height: Int, f: (u: Double, y: Int) -> Int): IntArray {
        val out = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val u = if (width <= 1) 0.0 else x.toDouble() / (width - 1)
                out[y * width + x] = argb(f(u, y))
            }
        }
        return out
    }

    @Test
    fun `不同宽度截图的重叠仍能识别`() {
        val aW = 800
        val aH = 200
        val a = pixelsNormalized(aW, aH) { u, y -> patternAt(u, y) }

        // B 宽 1000：头部 60 行逐行对应 A 的末 60 行内容，之后换成反相的不同内容
        val overlap = 60
        val bW = 1000
        val bH = 120
        val b = pixelsNormalized(bW, bH) { u, y ->
            if (y < overlap) patternAt(u, aH - overlap + y)
            else 235 - patternAt(u, y)
        }

        val n = ScreenshotStitcher.estimateOverlap(
            profile(a, aW, aH),
            profile(b, bW, bH)
        )
        assertTrue("实际重叠=$n，期望约 60", n in 57..62)
    }

    @Test
    fun `极窄与极宽截图不崩溃`() {
        val aW = 400
        val aH = 200
        val a = pixelsNormalized(aW, aH) { u, y -> patternAt(u, y) }

        // 反相内容：dHash 位模式与 A 完全相反，粗筛即可排除
        val bW = 1600
        val bH = 120
        val b = pixelsNormalized(bW, bH) { u, y -> 235 - patternAt(u, y) }

        val n = ScreenshotStitcher.estimateOverlap(
            profile(a, aW, aH),
            profile(b, bW, bH)
        )
        assertEquals(0, n)
    }
}