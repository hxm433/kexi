package com.kexi.timetable.importer

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * PDF 渲染倍率必须按页面像素封顶。
 *
 * 这组数字来自真实的崩溃场景：A3 扫描件按 3x 渲染是 9M 像素，
 * 连续几页就把低端机内存吃光。A4 3x（4.5M）仍应保留，别一刀切降清晰度。
 */
class PdfRenderScaleTest {

    private val maxPixels = 6_000_000

    @Test
    fun `A4 保持 3 倍`() {
        // 595 × 842 ≈ 501k，3x = 4.51M
        assertEquals(3, PdfRenderScale.of(595, 842, preferred = 3, maxPixels = maxPixels))
    }

    @Test
    fun `A3 自动降到 2 倍`() {
        // 842 × 1191 ≈ 1.00M，3x = 9.03M > 6M；2x = 4.01M
        assertEquals(2, PdfRenderScale.of(842, 1191, preferred = 3, maxPixels = maxPixels))
    }

    @Test
    fun `超大页面最低降到 1 倍`() {
        assertEquals(1, PdfRenderScale.of(3000, 4000, preferred = 2, maxPixels = maxPixels))
    }

    @Test
    fun `小页面不降清晰度`() {
        assertEquals(3, PdfRenderScale.of(200, 300, preferred = 3, maxPixels = maxPixels))
    }

    @Test
    fun `异常尺寸回退到首选倍率`() {
        assertEquals(2, PdfRenderScale.of(0, 0, preferred = 2, maxPixels = maxPixels))
        assertEquals(1, PdfRenderScale.of(0, 0, preferred = 0, maxPixels = maxPixels))
    }
}
