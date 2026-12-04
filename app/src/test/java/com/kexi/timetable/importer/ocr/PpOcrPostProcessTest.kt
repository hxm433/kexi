package com.kexi.timetable.importer.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PP-OCR 前后处理的纯逻辑。
 *
 * 这些是最容易写错、又最难从界面上发现的部分：
 * 尺寸对齐错了模型直接抛维度错误；CTC 解码错了输出乱码；
 * 框合并错了课程名会被切成两段。全部用 JVM 单测钉住。
 */
class PpOcrPostProcessTest {

    /** 用内部数据类造框，避免依赖 android.graphics（JVM 单测里全是 stub）。 */
    private fun box(left: Float, top: Float, right: Float, bottom: Float) =
        OcrBox(left, top, right, bottom)

    // ---------------- 尺寸 ----------------

    /**
     * 竖长图（手机截图 1080×2400）必须按**宽度**缩放，不能按最长边。
     *
     * 按最长边会把 1080×2400 压成 432×960，30px 高的字只剩 12px，
     * 识别结果大段丢失 —— 这就是「截图识别完全用不了」的直接原因。
     * 按宽度缩是 960×2133，同样 30px 的字保留 26.7px。
     */
    @Test
    fun `竖长截图按宽度缩放而不是最长边`() {
        val (w, h) = PpOcrPostProcess.detInputSize(1080, 2400)
        assertEquals("宽应等于目标宽度", 960, w)
        assertTrue("高必须远大于 960（按最长边会得到 960）", h > 2000)
        // 30px 的字缩放后不能低于 PP-OCR 的可读下限
        val shrunk = 30f * (h.toFloat() / 2400f)
        assertTrue("30px 的字缩放后只剩 ${shrunk}px，太模糊", shrunk > 20f)
    }

    @Test
    fun `宽高都是 32 的倍数`() {
        for ((sw, sh) in listOf(1080 to 2400, 1240 to 1720, 300 to 200, 4000 to 800)) {
            val (w, h) = PpOcrPostProcess.detInputSize(sw, sh)
            assertTrue("$sw×$sh → $w×$h 宽未对齐", w % 32 == 0)
            assertTrue("$sw×$sh → $w×$h 高未对齐", h % 32 == 0)
        }
    }

    /** 超长图（拼接课表）必须被总像素上限压住，否则 3 通道 float 会吃几十 MB。 */
    @Test
    fun `超长图受总像素上限约束`() {
        val (w, h) = PpOcrPostProcess.detInputSize(1080, 12000)
        val pixels = w.toLong() * h.toLong()
        assertTrue("总像素 $pixels 超过上限", pixels <= PpOcrPostProcess.DET_MAX_PIXELS * 1.1)
    }

    @Test
    fun `小图不放大`() {
        val (w, h) = PpOcrPostProcess.detInputSize(300, 200)
        assertEquals("宽对齐到 32", 320, w)
        assertEquals("高对齐到 32", 224, h)
    }

    @Test
    fun `宽高为 0 时不崩`() {
        val (w, h) = PpOcrPostProcess.detInputSize(0, 0)
        assertEquals(32, w)
        assertEquals(32, h)
    }

    // ---------------- CTC 解码 ----------------

    private val chars = listOf(" ", "a", "b", "c")

    /**
     * 构造 T×C 的 logits：每步把期望类别的值给到 1.0，其余 0。
     */
    private fun logits(vararg steps: Int, classes: Int = 4): FloatArray {
        val out = FloatArray(steps.size * classes)
        steps.forEachIndexed { t, cls ->
            out[t * classes + cls] = 1f
        }
        return out
    }

    @Test
    fun `跳过 blank 并合并重复`() {
        // a, a, blank, b, blank, c  →  "abc"
        val (text, _) = PpOcrPostProcess.ctcDecode(
            logits(1, 1, 0, 2, 0, 3), 6, 4, chars
        )
        assertEquals("abc", text)
    }

    @Test
    fun `两个相同字符被 blank 隔开时保留两个`() {
        // a, blank, a → "aa"（这正是 CTC 用 blank 的目的）
        val (text, _) = PpOcrPostProcess.ctcDecode(logits(1, 0, 1), 3, 4, chars)
        assertEquals("aa", text)
    }

    @Test
    fun `全 blank 返回空串且置信度为 0`() {
        val (text, conf) = PpOcrPostProcess.ctcDecode(logits(0, 0, 0), 3, 4, chars)
        assertEquals("", text)
        assertEquals(0f, conf, 0.0001f)
    }

    @Test
    fun `超出字典长度的类别被跳过`() {
        // 模型类别数（6906）通常大于字典条目数，这两者差 1~2 是正常现象。
        // 给一个超出 chars 的类别，应被跳过而不是抛 IndexOutOfBounds。
        val classes = 10
        val arr = FloatArray(2 * classes)
        arr[0 * classes + 1] = 1f      // a
        arr[1 * classes + 9] = 1f      // 越界类别
        val (text, _) = PpOcrPostProcess.ctcDecode(arr, 2, classes, chars)
        assertEquals("a", text)
    }

    // ---------------- 框合并 ----------------

    @Test
    fun `纵向重叠且水平相邻的框合并`() {
        // 「高等数学」被断开成「高等」+「数学」
        val a = box(10f, 100f, 60f, 130f)
        val b = box(62f, 101f, 110f, 130f)
        val merged = PpOcrPostProcess.mergeCollinear(listOf(a, b))
        assertEquals("应合并成一个框", 1, merged.size)
        assertEquals(10f, merged[0].left, 0.01f)
        assertEquals(110f, merged[0].right, 0.01f)
    }

    /**
     * 上下两行不合并。
     */
    @Test
    fun `上下两行不合并`() {
        // 同一列但纵向错开一行，不能合并成一门课
        val a = box(10f, 100f, 60f, 130f)
        val b = box(10f, 132f, 60f, 162f)
        val merged = PpOcrPostProcess.mergeCollinear(listOf(a, b))
        assertEquals("不同行不该合并", 2, merged.size)
    }

    /**
     * 表头相邻的「星期一」「星期二」不能被合并成一行。
     *
     * 这是真机实测踩到的：间隙阈值取 1.5 倍行高时，表头七个星期单元格
     * 被连成「星期一星期二星期三星期四」，`TableGridParser` 就找不到表头了，
     * 整张表退化成「没找到星期表头」。
     *
     * 两格中心间距 170px、宽 100px、行高 30px → 间隙 70px，
     * 是行高的 2.3 倍，任何合理阈值都不该合并。这条测试的意义是防止
     * 有人把阈值调回去"为了合并更彻底"。
     */
    @Test
    fun `表头相邻单元格不合并`() {
        val days = (0..6).map { i ->
            val left = 100f + i * 170f
            box(left, 200f, left + 100f, 230f)
        }
        val merged = PpOcrPostProcess.mergeCollinear(days)
        assertEquals("七个星期单元格必须保持独立", 7, merged.size)
    }

    /**
     * 同一句话内被切开的字仍要合并。
     *
     * 与上一条构成双向约束：间隙 2px（远小于行高 30 的 0.35 倍）必须合并，
     * 间隙 70px 必须不合并。只测一边的话，把阈值调到 0 或调到 10 都能过。
     */
    @Test
    fun `紧邻的断字仍合并`() {
        val a = box(10f, 100f, 60f, 130f)
        val b = box(62f, 100f, 112f, 130f)
        assertEquals("间隙 2px 应合并", 1, PpOcrPostProcess.mergeCollinear(listOf(a, b)).size)
    }

    @Test
    fun `间隔过大的同列框不合并`() {
        // 水平间隙 200px，远大于行高 30 的 0.35 倍
        val a = box(10f, 100f, 60f, 130f)
        val b = box(260f, 100f, 320f, 130f)
        val merged = PpOcrPostProcess.mergeCollinear(listOf(a, b))
        assertEquals("间隙过大不该合并", 2, merged.size)
    }

    @Test
    fun `空列表与单元素直接返回`() {
        assertEquals(0, PpOcrPostProcess.mergeCollinear(emptyList()).size)
        val one = listOf(box(0f, 0f, 10f, 10f))
        assertEquals(1, PpOcrPostProcess.mergeCollinear(one).size)
    }

    // ---------------- 概率图 → 框 ----------------

    /** 在 w×h 的概率图上画一个实心矩形块。 */
    private fun probWithBlock(
        w: Int, h: Int,
        l: Int, t: Int, r: Int, b: Int,
        value: Float = 0.9f
    ): FloatArray {
        val p = FloatArray(w * h)
        for (y in t until b) for (x in l until r) p[y * w + x] = value
        return p
    }

    @Test
    fun `概率图上的一块区域被检成一个框`() {
        val prob = probWithBlock(64, 64, 10, 20, 50, 40)
        // unclipRatio=0 关掉膨胀，验证连通域边界本身是否精确
        val boxes = PpOcrPostProcess.boxesFromProbMap(prob, 64, 64, 1f, 1f, unclipRatio = 0f)
        assertEquals("应只有 1 个框", 1, boxes.size)
        assertEquals(10f, boxes[0].left, 0.5f)
        assertEquals(20f, boxes[0].top, 0.5f)
        assertEquals(50f, boxes[0].right, 0.5f)
        assertEquals(40f, boxes[0].bottom, 0.5f)
    }

    /**
     * unclip 膨胀必须生效。
     *
     * 这是实测踩出来的：不做膨胀时识别结果出现「教三20」丢末位、
     * 「形势与政饼」「艇率论与数理统计」这类错字，而框数完全正常 ——
     * 只在真实图片上才能发现，所以这里用公式把它钉住。
     */
    @Test
    fun `unclip 按公式向外膨胀`() {
        val prob = probWithBlock(64, 64, 10, 20, 50, 40)
        val core = PpOcrPostProcess.boxesFromProbMap(prob, 64, 64, 1f, 1f, unclipRatio = 0f)[0]
        val grown = PpOcrPostProcess.boxesFromProbMap(prob, 64, 64, 1f, 1f, unclipRatio = 1.5f)[0]

        val bw = core.right - core.left       // 40
        val bh = core.bottom - core.top       // 20
        val expected = bw * bh * 1.5f / (2f * (bw + bh))   // 600/120 = 5

        assertEquals("左边界外扩 distance", core.left - expected, grown.left, 0.01f)
        assertEquals("右边界外扩 distance", core.right + expected, grown.right, 0.01f)
        assertEquals("上边界外扩 distance", core.top - expected, grown.top, 0.01f)
        assertEquals("下边界外扩 distance", core.bottom + expected, grown.bottom, 0.01f)
    }

    @Test
    fun `膨胀后框不会小于原框`() {
        val prob = probWithBlock(64, 64, 10, 20, 50, 40)
        val g = PpOcrPostProcess.boxesFromProbMap(prob, 64, 64, 1f, 1f, unclipRatio = 1.5f)[0]
        assertTrue("宽应变大", g.right - g.left > 40f)
        assertTrue("高应变大", g.bottom - g.top > 20f)
    }

    @Test
    fun `全低概率时没有框`() {
        val prob = FloatArray(64 * 64) { 0.1f }
        assertTrue(PpOcrPostProcess.boxesFromProbMap(prob, 64, 64, 1f, 1f).isEmpty())
    }

    @Test
    fun `过细的框被丢弃`() {
        // 1px 宽的竖线（表格线会被误检成这种）
        val prob = probWithBlock(64, 64, 10, 10, 12, 60)
        assertTrue(
            "细长条应被 minSide 过滤掉",
            PpOcrPostProcess.boxesFromProbMap(prob, 64, 64, 1f, 1f).isEmpty()
        )
    }

    @Test
    fun `缩放系数被作用到坐标上`() {
        // 概率图是缩小后的，坐标要乘回原图
        val prob = probWithBlock(32, 32, 10, 10, 20, 20)
        val boxes = PpOcrPostProcess.boxesFromProbMap(prob, 32, 32, 2f, 2f, unclipRatio = 0f)
        assertEquals(1, boxes.size)
        assertEquals(20f, boxes[0].left, 0.5f)
        assertEquals(40f, boxes[0].right, 0.5f)
    }
}