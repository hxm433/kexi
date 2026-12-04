package com.kexi.timetable.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.core.log.DiagLog
import com.kexi.timetable.importer.dayIndexOf
import com.kexi.timetable.importer.ocr.PpOcrEngine
import com.kexi.timetable.importer.parser.OcrBlock
import kotlin.coroutines.cancellation.CancellationException

/**
 * 本地 OCR + PDF 入口。
 *
 * 只做一件事：**把图/PDF 变成「带坐标的文本块」**。表格重建交给 `OcrTableParser`。
 *
 * PDF 策略：先抽文字层（电子版课表都有，又快又准），抽不到才逐页渲染成图走 OCR。
 *
 * 识别由 [PpOcrEngine] 完成（PP-OCR 模型 + ONNX Runtime，全离线），
 * 不再依赖 ML Kit —— 后者那个 bundled so 单独占 39.13 MB，是包体积的 83%。
 */
class OcrEngine(private val context: Context) {

    private companion object {
        /**
         * 单页渲染总像素上限（6M 像素 ≈ ARGB_8888 24MB）。
         *
         * A4 3x 是 4.5M，允许；A3 3x 是 9M，自动降到 2x。
         * 固定倍率在扫描件/大纸型上会连续分配几十 MB，低端机直接 OOM。
         */
        const val MAX_PDF_PIXELS = 6_000_000

        /**
         * 识别引擎：**进程内唯一**。
         *
         * 模型加载要几百毫秒、几十 MB 内存。`ImportRepository` 每次导入都会新建
         * `OcrEngine`，把引擎挂在实例上等于「每次导入重新加载一遍模型」。
         * 一张 PDF 课表要走「整页 1 次 + 每列 7 次」共 8 次识别，
         * 放在这里就只加载一次，进程退出时随进程回收。
         */
        @Volatile
        private var engine: PpOcrEngine? = null

        fun engineOf(context: Context): PpOcrEngine {
            engine?.let { if (it.isReady) return it }
            synchronized(this) {
                engine?.let { if (it.isReady) return it }
                val dir = File(context.filesDir, "ocr")
                // 首次使用把 assets 里的模型解到 filesDir。
                // 失败原因由 installFromAssets 返回，交给 PpOcrEngine 一起报出去，
                // 免得用户只看到「模型没能加载」却不知道是磁盘满还是资源缺失。
                val installError = PpOcrEngine.installFromAssets(context, dir)
                return PpOcrEngine(dir).also {
                    if (!it.load() && installError != null && it.loadError == null) {
                        // 模型文件本身有问题时，把解包阶段的错误也带上
                        DiagLog.warn("OcrEngine", "模型解包失败：$installError")
                    }
                    engine = it
                }
            }
        }
    }

    /**
     * 按页面尺寸选渲染倍率：先保证整页能分配，再谈清晰度。
     */
    private fun renderScale(page: PdfRenderer.Page, preferred: Int, maxPixels: Int): Int =
        PdfRenderScale.of(page.width, page.height, preferred, maxPixels)

    fun isPdf(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()

    /** 图片字节 → 文本块。EXIF 纠向、必要时二值化都在这条路上。 */
    suspend fun recognizeImage(bytes: ByteArray, warnings: MutableList<String>): List<OcrBlock> {
        val bmp = ImagePreprocessor.decode(bytes)
            ?: run {
                warnings += "无法解码图片，请确认选择的是图片文件"
                return emptyList()
            }
        return recognizeBitmapWithFallback(bmp, warnings).also { bmp.recycle() }
    }

    /**
     * 位图 → 文本块。
     *
     * 三道兜底，按代价从低到高：
     * 1. 原图
     * 2. **上下颠倒再试**（EXIF 正常但内容倒置的情况：手机倒着拍、截图后旋转过）
     * 3. Bradley 二值化（弱光/强反光）
     *
     * 第 2 条是实测补的：ML Kit 自带朝向判断，换成本地 PP-OCR 后这层能力没了，
     * 一张内容倒置的课表只能识别出 1 门课（还抛出「没解析出课程」）。
     * DBNet 对倒置文字几乎检不出框，翻 180° 后立刻恢复。
     */
    suspend fun recognizeBitmapWithFallback(
        bmp: Bitmap,
        warnings: MutableList<String>
    ): List<OcrBlock> {
        val lum = runCatching { ImagePreprocessor.meanLuminance(bmp) }.getOrDefault(160.0)
        var best = catchingCancellable { recognizeBitmap(bmp) }.getOrDefault(emptyList())

        // 结果太少时先怀疑方向，再怀疑亮度过曝/过暗 —— 翻转比重做二值化更可能救回来，
        // 而且不改变笔画粗细，不会把细字抹掉。
        if (best.size < 8) {
            val flipped = runCatching { flip180(bmp) }.getOrNull()
            if (flipped != null) {
                val second = catchingCancellable { recognizeBitmap(flipped) }.getOrDefault(emptyList())
                flipped.recycle()
                if (second.size > best.size) {
                    best = second
                    warnings += "ℹ 图片方向看起来是倒的，已翻转后重新识别"
                }
            }
        }

        if (best.size < 8 || ImagePreprocessor.needsBinarize(lum)) {
            val bin = runCatching { ImagePreprocessor.bradleyBinarize(bmp) }.getOrNull()
            if (bin != null) {
                val second = catchingCancellable { recognizeBitmap(bin) }.getOrDefault(emptyList())
                bin.recycle()
                if (second.size > best.size) {
                    best = second
                    warnings += "ℹ 图片亮度 ${"%.0f".format(lum)}，已用自适应二值化重新识别"
                }
            }
        }
        return best
    }

    /** 旋转 180°。不用 Matrix 的 90°/270°：课表基本都是正向或倒置两种。 */
    private fun flip180(src: Bitmap): Bitmap {
        val m = android.graphics.Matrix().apply { postRotate(180f) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    /** PDF 字节 → 文本块：文字层优先，扫描件回落 OCR。 */
    suspend fun recognizePdf(bytes: ByteArray, warnings: MutableList<String>): List<OcrBlock> {
        val textLayer = catchingCancellable { PdfTextEngine.extract(context, bytes) }.getOrDefault(emptyList())
        if (textLayer.size >= 8) return textLayer

        warnings += "ℹ PDF 没有文字层，按扫描件逐页识别（较慢）"
        return renderAndRecognize(bytes, warnings)
    }

    /** 只要文字层，不做 OCR（给「文字层可能缺列信息，需要判断要不要改走 OCR」用）。 */
    suspend fun textLayerOf(bytes: ByteArray): List<OcrBlock> =
        catchingCancellable { PdfTextEngine.extract(context, bytes) }.getOrDefault(emptyList())

    /**
     * 按「星期列」逐列裁切后再 OCR。
     *
     * 整页 OCR 时 ML Kit 会把相邻两列的文字合成一块（表格线太细，它看不见），
     * 于是「周三」的内容跑到「周四」去。先整页认一次拿到表头的列中心，
     * 再按列裁图分别识别，块就不会跨列了。
     */
    suspend fun recognizePdfByColumns(bytes: ByteArray, warnings: MutableList<String>): List<OcrBlock> {
        val tmp = File(context.cacheDir, "kexi_col_${System.currentTimeMillis()}.pdf")
        return try {
            tmp.writeBytes(bytes)
            val out = ArrayList<OcrBlock>()
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    for (p in 0 until renderer.pageCount) {
                        renderer.openPage(p).use { page ->
                            val scale = renderScale(page, preferred = 3, maxPixels = MAX_PDF_PIXELS)
                            val full = Bitmap.createBitmap(
                                page.width * scale, page.height * scale, Bitmap.Config.ARGB_8888
                            )
                            try {
                                full.eraseColor(Color.WHITE)
                                page.render(full, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                val header = recognizeBitmap(full)
                                val days = header.filter {
                                    dayIndexOf(it.text) != null
                                }
                                if (days.size >= 3) {
                                    // 表头块原样保留：切格时要靠它们定位列
                                    out += header
                                    val sorted = days.sortedBy { it.cx }
                                    val headerBottom = days.maxOf { it.bottom } + 4
                                    for (i in sorted.indices) {
                                        val cx = sorted[i].cx
                                        val lo = if (i == 0) (cx - (sorted[1].cx - cx) / 2).coerceAtLeast(0)
                                        else (sorted[i - 1].cx + cx) / 2
                                        val hi = if (i == sorted.lastIndex) full.width
                                        else (cx + sorted[i + 1].cx) / 2
                                        if (hi - lo < 20) continue
                                        val crop = Bitmap.createBitmap(
                                            full, lo, headerBottom.coerceIn(0, full.height - 1),
                                            (hi - lo).coerceAtMost(full.width - lo),
                                            (full.height - headerBottom).coerceAtLeast(1)
                                        )
                                        try {
                                            recognizeBitmap(crop).forEach {
                                                out += it.copy(
                                                    left = it.left + lo,
                                                    right = it.right + lo,
                                                    top = it.top + headerBottom,
                                                    bottom = it.bottom + headerBottom
                                                )
                                            }
                                        } finally {
                                            crop.recycle()
                                        }
                                    }
                                    // 左侧「节次/时间」列也留着：判断行位置要用
                                    val firstLo = (sorted[0].cx - (sorted[1].cx - sorted[0].cx) / 2).coerceAtLeast(0)
                                    if (firstLo > 30) {
                                        val crop = Bitmap.createBitmap(
                                            full, 0, headerBottom, firstLo, full.height - headerBottom
                                        )
                                        try {
                                            recognizeBitmap(crop).forEach {
                                                out += it.copy(
                                                    top = it.top + headerBottom, bottom = it.bottom + headerBottom
                                                )
                                            }
                                        } finally {
                                            crop.recycle()
                                        }
                                    }
                                } else {
                                    out += header
                                }
                            } finally {
                                full.recycle()
                            }
                        }
                    }
                }
            }
            out
        } catch (e: CancellationException) {
            // 取消必须原样抛出：否则用户退出导入后这里会继续返回空列表，
            // 上层把「被取消」当成「识别失败」，弹出与真实原因无关的提示。
            throw e
        } catch (e: Throwable) {
            warnings += "PDF 分列识别失败：${e.message}"
            emptyList()
        } finally {
            runCatching { tmp.delete() }
        }
    }

    /** 强制逐页渲染 + OCR。文字层结构不可靠时用它兜底。 */
    suspend fun renderPdf(bytes: ByteArray, warnings: MutableList<String>): List<OcrBlock> =
        renderAndRecognize(bytes, warnings)

    private suspend fun renderAndRecognize(bytes: ByteArray, warnings: MutableList<String>): List<OcrBlock> {
        val tmp = File(context.cacheDir, "kexi_import_${System.currentTimeMillis()}.pdf")
        return try {
            tmp.writeBytes(bytes)
            val out = ArrayList<OcrBlock>()
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    for (i in 0 until renderer.pageCount) {
                        renderer.openPage(i).use { page ->
                            val scale = renderScale(page, preferred = 2, maxPixels = MAX_PDF_PIXELS)
                            val bmp = Bitmap.createBitmap(
                                page.width * scale, page.height * scale, Bitmap.Config.ARGB_8888
                            )
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            out += catchingCancellable { recognizeBitmap(bmp) }.getOrDefault(emptyList())
                            bmp.recycle()
                        }
                    }
                }
            }
            out
        } catch (e: CancellationException) {
            // 同上：取消不是失败。
            throw e
        } catch (e: Throwable) {
            warnings += "PDF 渲染失败：${e.message}"
            emptyList()
        } finally {
            runCatching { tmp.delete() }
        }
    }

    /** 位图 → 文本块（本地 PP-OCR）。 */
    suspend fun recognizeBitmap(bitmap: Bitmap): List<OcrBlock> {
        val e = engineOf(context)
        if (!e.isReady) {
            throw IllegalStateException(
                "OCR 模型没能加载（APK 里的 ocr/ 资源缺失或损坏），请重新安装应用"
            )
        }
        // 推理在 IO 线程跑：单张截图在模拟器上约 2 秒，不能在主线程。
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            e.recognize(bitmap)
        }
    }
}
