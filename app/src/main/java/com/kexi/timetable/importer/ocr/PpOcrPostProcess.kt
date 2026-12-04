package com.kexi.timetable.importer.ocr

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 一个文本框（像素坐标，左上 / 右下）。
 *
 * 不用 `android.graphics.RectF`：那个类的方法在 JVM 单测里全是 stub，
 * 一调用就抛 "not mocked"。OCR 前后处理是最需要单测的部分，不能因为
 * 借了个 Android 类型就变成只能在真机上验。
 */
internal data class OcrBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * PP-OCR 的前后处理：**纯函数，不依赖推理引擎，也不依赖 Android 图形类**。
 *
 * 拆出来的原因：这部分逻辑（归一化、DBNet 后处理、CTC 贪心解码）最容易出错，
 * 而它一旦出错表现为「识别出乱码」或「框全挤在一起」，很难从界面上看出来。
 * 放在这里就能用 JVM 单测直接验证，不需要连真机。
 */
internal object PpOcrPostProcess {

    /** 检测输入的**目标宽度**（不是最长边，原因见 [detInputSize]）。 */
    const val DET_TARGET_WIDTH = 960

    /**
     * 检测输入的总像素上限。
     *
     * 960 宽 × 2133 高（1080×2400 截图）≈ 2.05M 像素，正常。
     * 上限给 4M：约是 960×4200，能覆盖绝大多数长截图；
     * 再长的图（拼接的整学期课表）等比缩小，避免 float 张量把内存吃满
     * （4M 像素 → 3 通道 float ≈ 48MB）。
     */
    const val DET_MAX_PIXELS = 4_000_000

    /** 检测输入的边长必须是 32 的倍数（DBNet 的下采样层数）。 */
    const val DET_STRIDE = 32

    /** 识别输入固定高 48。 */
    const val REC_HEIGHT = 48

    /** 识别输入最大宽。PP-OCRv5/v6 是动态宽度，320 足够覆盖长课程名。 */
    const val REC_MAX_WIDTH = 320

    /** ImageNet 均值/方差，与 PaddleOCR 训练时一致。 */
    private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    /**
     * 检测输入的缩放尺寸。
     *
     * ## 为什么按「宽度」而不是「最长边」限制
     *
     * 这是实测踩出来的。手机截图是竖长图（1080×2400），按最长边缩到 960：
     *
     * ```
     * 1080×2400 --(最长边 960)--> 432×960   缩放 0.400
     * 原图 30px 高的字 → 12px（PP-OCR 下限 10px，几乎不可读）
     *
     * 1080×2400 --(宽度 960)----> 960×2133  缩放 0.889
     * 原图 30px 高的字 → 26.7px（清晰）
     * ```
     *
     * 竖长图按最长边缩等于把字压掉六成，识别结果会大段丢失——
     * 表现就是「截图识别完全无法用」，而同一份课表的横向 PDF 却正常。
     *
     * 代价是竖长图的计算量变大。所以同时设了**总像素上限**：
     * 超过就走等比缩小，防止一张超长截图把内存吃满。
     */
    fun detInputSize(
        srcW: Int,
        srcH: Int,
        targetWidth: Int = DET_TARGET_WIDTH,
        maxPixels: Int = DET_MAX_PIXELS
    ): Pair<Int, Int> {
        if (srcW <= 0 || srcH <= 0) return DET_STRIDE to DET_STRIDE

        // 先按宽度定缩放比；小图不放大
        var scale = if (srcW > targetWidth) targetWidth.toFloat() / srcW else 1f
        // 再按总像素封顶：超长截图等比再压一次
        val pixels = (srcW * scale) * (srcH * scale)
        if (pixels > maxPixels) {
            scale *= kotlin.math.sqrt(maxPixels / pixels)
        }
        val w = alignUp((srcW * scale).roundToInt())
        val h = alignUp((srcH * scale).roundToInt())
        return w to h
    }

    private fun alignUp(v: Int): Int {
        val a = max(v, DET_STRIDE)
        val r = a % DET_STRIDE
        return if (r == 0) a else a + (DET_STRIDE - r)
    }

    /**
     * 位图 → NCHW float 张量（1×3×H×W），归一化到 ImageNet 分布。
     *
     * 灰色图（课表扫描件常见）在 `getPixels` 后天然是 R=G=B，
     * 复制到三个通道即可，不需要单独判断通道数。
     */
    fun toDetTensor(bmp: Bitmap, dstW: Int, dstH: Int): FloatArray {
        val scaled = Bitmap.createScaledBitmap(bmp, dstW, dstH, true)
        val w = scaled.width
        val h = scaled.height
        val px = IntArray(w * h)
        scaled.getPixels(px, 0, w, 0, 0, w, h)
        if (scaled !== bmp) scaled.recycle()

        val plane = w * h
        val out = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            out[i] = ((r / 255f) - MEAN[0]) / STD[0]
            out[plane + i] = ((g / 255f) - MEAN[1]) / STD[1]
            out[2 * plane + i] = ((b / 255f) - MEAN[2]) / STD[2]
        }
        return out
    }

    /** 文本条 → 1×3×48×W 张量，归一化到 [-1, 1]（PaddleOCR 识别分支的约定）。 */
    fun toRecTensor(crop: Bitmap): Triple<FloatArray, Int, Int> {
        val ratio = crop.width.toFloat() / crop.height.coerceAtLeast(1)
        var w = (REC_HEIGHT * ratio).roundToInt()
        w = w.coerceIn(16, REC_MAX_WIDTH)
        val scaled = Bitmap.createScaledBitmap(crop, w, REC_HEIGHT, true)
        val sw = scaled.width
        val px = IntArray(sw * REC_HEIGHT)
        scaled.getPixels(px, 0, sw, 0, 0, sw, REC_HEIGHT)
        if (scaled !== crop) scaled.recycle()

        val plane = sw * REC_HEIGHT
        val out = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            out[i] = (r / 255f - 0.5f) / 0.5f
            out[plane + i] = (g / 255f - 0.5f) / 0.5f
            out[2 * plane + i] = (b / 255f - 0.5f) / 0.5f
        }
        return Triple(out, sw, REC_HEIGHT)
    }

    /**
     * DBNet 概率图 → 文本框。
     *
     * 纯 Kotlin 的连通域（BFS），不引 OpenCV（那又是几 MB）。
     *
     * ## unclip 膨胀
     *
     * DBNet 输出的概率图是「文字核心区」，比真实字形**小一圈**。
     * PaddleOCR 的标准做法是把框向外扩 `unclip_ratio` 倍（`distance = area * ratio / perimeter`），
     * 否则裁图会切掉字的最外圈笔画。
     *
     * 这一条是踩出来的：第一版省掉膨胀，实测识别结果出现
     * 「教三20」丢了末位数字、「形势与政饼」「艇率论与数理统计」这种错字，
     * 而块数（55/56）与参考实现一致 —— 只看数量完全发现不了。
     *
     * @param scaleX 概率图 x → 原图 x 的倍率
     * @param scaleY 概率图 y → 原图 y 的倍率
     */
    fun boxesFromProbMap(
        prob: FloatArray,
        width: Int,
        height: Int,
        scaleX: Float,
        scaleY: Float,
        textThresh: Float = 0.3f,
        boxThresh: Float = 0.5f,
        minSide: Int = 3,
        unclipRatio: Float = 1.5f
    ): List<OcrBox> {
        if (width <= 0 || height <= 0) return emptyList()
        if (prob.size < width * height) return emptyList()
        val visited = BooleanArray(width * height)
        val out = ArrayList<OcrBox>()

        for (start in 0 until width * height) {
            if (visited[start]) continue
            if (prob[start] <= textThresh) {
                visited[start] = true
                continue
            }

            // BFS 收集一个连通域。队列用 IntArray 而不是 ArrayDeque<Int>：
            // 1080p 图上可能有几十万个前景像素，装箱的代价很实在。
            val queue = IntArray(width * height)
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var minX = width
            var maxX = -1
            var minY = height
            var maxY = -1
            var sum = 0.0
            var count = 0

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % width
                val y = idx / width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                sum += prob[idx]
                count++

                // 四邻域逐个显式判断。不要抽成「帮助函数里自增 tail」的写法 ——
                // 那样 tail 的修改在闭包里，很容易写成不生效的死代码。
                if (x > 0) {
                    val n = idx - 1
                    if (!visited[n]) {
                        visited[n] = true
                        if (prob[n] > textThresh) queue[tail++] = n
                    }
                }
                if (x + 1 < width) {
                    val n = idx + 1
                    if (!visited[n]) {
                        visited[n] = true
                        if (prob[n] > textThresh) queue[tail++] = n
                    }
                }
                if (y > 0) {
                    val n = idx - width
                    if (!visited[n]) {
                        visited[n] = true
                        if (prob[n] > textThresh) queue[tail++] = n
                    }
                }
                if (y + 1 < height) {
                    val n = idx + width
                    if (!visited[n]) {
                        visited[n] = true
                        if (prob[n] > textThresh) queue[tail++] = n
                    }
                }
            }

            if (maxX < 0 || minY >= height) continue
            if (count == 0) continue
            // 框内平均概率：只有边界一圈的噪声框会在这里被丢掉
            if (sum / count < boxThresh) continue
            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            if (bw < minSide || bh < minSide) continue

            // unclip：按 PaddleOCR 的公式把框向外扩。
            // distance = area * ratio / perimeter，宽高各加 2*distance。
            val area = (bw * bh).toFloat()
            val perimeter = 2f * (bw + bh)
            val distance = if (perimeter <= 0f) 0f else area * unclipRatio / perimeter
            val ul = minX - distance
            val ut = minY - distance
            val ur = maxX + 1 + distance
            val ub = maxY + 1 + distance

            out += OcrBox(
                left = ul * scaleX,
                top = ut * scaleY,
                right = ur * scaleX,
                bottom = ub * scaleY
            )
        }
        return mergeCollinear(out)
    }

    /**
     * 合并同一条文本被拆成多段的情况。
     *
     * DBNet 在细笔画处会断开（尤其「高」「等」这种多横的字），
     * 结果一个课程名被切成 2~3 个框，识别出来就是「高数」「学」两段。
     *
     * ## 间隙阈值为什么是 0.35 倍行高
     *
     * 一开始用 1.5 倍，结果把表格表头「星期一」「星期二」…这些**本来就并排的
     * 独立单元格**合并成了一整行「星期一星期二星期三星期四」，表头直接作废。
     * 实测正常字间距（同一句话内）小于行高的 0.3 倍，而相邻单元格的间距
     * 至少是行高的 0.5 倍以上，0.35 能干净分开这两类。
     */
    fun mergeCollinear(boxes: List<OcrBox>, maxGapRatio: Float = 0.35f): List<OcrBox> {
        if (boxes.size <= 1) return boxes
        val list = boxes.sortedWith(compareBy({ it.top }, { it.left })).toMutableList()
        var changed = true
        while (changed) {
            changed = false
            outer@ for (i in list.indices) {
                for (j in i + 1 until list.size) {
                    val a = list[i]
                    val b = list[j]
                    val hA = a.height
                    val hB = b.height
                    if (hA <= 0f || hB <= 0f) continue
                    val overlap = min(a.bottom, b.bottom) - max(a.top, b.top)
                    if (overlap < min(hA, hB) * 0.6f) continue
                    // 间隙：两框之间的空白宽度（重叠时为负）
                    val gap = max(b.left - a.right, a.left - b.right)
                    if (gap > min(hA, hB) * maxGapRatio) continue
                    list[i] = OcrBox(
                        left = min(a.left, b.left),
                        top = min(a.top, b.top),
                        right = max(a.right, b.right),
                        bottom = max(a.bottom, b.bottom)
                    )
                    list.removeAt(j)
                    changed = true
                    break@outer
                }
            }
        }
        return list
    }

    /**
     * CTC 贪心解码。
     *
     * `logits` 形状是 T×C（T 个时间步、C 个字符类别）。规则：
     * 每步取 argmax；跳过 blank(0)；合并相邻重复；`idx -> chars[idx]`。
     *
     * 返回文本与置信度（有效字符的平均概率）。
     */
    fun ctcDecode(logits: FloatArray, steps: Int, classes: Int, chars: List<String>): Pair<String, Float> {
        if (steps <= 0 || classes <= 0) return "" to 0f
        if (logits.size < steps * classes) return "" to 0f
        val sb = StringBuilder()
        var prev = -1
        var confSum = 0f
        var confCount = 0
        for (t in 0 until steps) {
            val base = t * classes
            var best = 0
            var bestV = logits[base]
            for (c in 1 until classes) {
                val v = logits[base + c]
                if (v > bestV) {
                    bestV = v
                    best = c
                }
            }
            if (best != 0 && best != prev && best < chars.size) {
                sb.append(chars[best])
                confSum += bestV
                confCount++
            }
            prev = best
        }
        return sb.toString() to if (confCount == 0) 0f else confSum / confCount
    }

    /**
     * 框 → 裁图。
     *
     * 不做透视矫正（表格里的文字基本水平），只按外接矩形裁，
     * 再内缩 [pad] 像素避免把表格线裁进去。
     */
    fun crop(bmp: Bitmap, box: OcrBox, pad: Int = 1): Bitmap? {
        val l = (box.left + pad).toInt().coerceIn(0, bmp.width - 1)
        val t = (box.top + pad).toInt().coerceIn(0, bmp.height - 1)
        val r = (box.right - pad).toInt().coerceIn(l + 1, bmp.width)
        val b = (box.bottom - pad).toInt().coerceIn(t + 1, bmp.height)
        if (r - l < 4 || b - t < 4) return null
        return Bitmap.createBitmap(bmp, l, t, r - l, b - t)
    }
}