package com.kexi.timetable.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.importer.stitch.DraftMerger
import com.kexi.timetable.importer.stitch.ScreenshotStitcher

/**
 * 图像入口管线：多张截图 → 拼接去重或逐张识别 → 合并草稿。
 */
internal class ImportImagePipeline(
    private val context: Context,
    private val repo: KexiRepository,
    private val builder: OcrScheduleBuilder,
    private val filePipeline: ImportFilePipeline
) {

    /**
     * 多张截图导入：先尝试图像层拼接去重（重叠区只识别一次），
     * 拼接不可行时回落「逐张解析 + 结构化合并」。
     *
     * 两条路给出同样的正确性，只是代价不同：
     * 拼接成功时 OCR 只跑一次，且重叠区被物理裁掉，不会出现重复条目；
     * 拼接不可行时每张单独识别，重复条目交给 [DraftMerger] 按「课名+星期+起始节次」收敛。
     */
    suspend fun parseImagesBytes(images: List<ByteArray>): ParsedSchedule {
        if (images.isEmpty()) error("没有可识别的图片")

        // 单张：与「单选文件」走**完全相同**的一条路。
        //
        // 不要在这里提前 decode —— 那等于把同一张图 decode 两遍（先给拼接备用，
        // 再被 parseFileBytes 解一次），多占一份 4MB 级内存，低端机/模拟器上第二次
        // decode 会失败，而错误被包装成「没有可识别的图片」，真实原因（内存）被盖住。
        // 实测：预 decode 后再复用 bitmap 也拼不出表格结构，等于绕了一圈还更差。
        if (images.size == 1) return filePipeline.parseFileBytes(images[0])

        val e = repo.loadEnv()
        val warnings = ArrayList<String>()

        // 单张解码失败只记警告，不让整批报废（用户常常一次框选 9 张，其中一张是误选）
        val bitmaps = ArrayList<Bitmap>(images.size)
        for ((i, bytes) in images.withIndex()) {
            val bmp = runCatching { ImagePreprocessor.decode(bytes) }.getOrNull()
            if (bmp == null) warnings += "第 ${i + 1} 张图片无法解码，已跳过"
            else bitmaps += bmp
        }
        if (bitmaps.isEmpty()) error("没有可识别的图片")

        try {
            // 拼接失败的具体原因由 stitch 自己写进 warnings，这里只兜异常路径
            val stitched = runCatching { stitch(bitmaps, warnings) }
                .onFailure { warnings += "截图拼接失败：${it.message ?: it.javaClass.simpleName}" }
                .getOrNull()
            if (stitched != null) {
                try {
                    val blocks = OcrEngine(context).recognizeBitmapWithFallback(stitched, warnings)
                    // 照抄 parseFileBytes 的图片分支：同一个 OCR 结果装配入口
                    return builder.ocrToSchedule(blocks, warnings, ImportRepository.SOURCE_OCR_IMG, e)
                } catch (err: Exception) {
                    // 只吞 Exception：OutOfMemoryError / StackOverflowError 这类
                    // Error 必须继续上抛（吞掉会让进程处于未知状态，且回落逻辑
                    // 在内存已满时再跑一遍只会二次崩溃）。取消信号原样抛出。
                    if (err is kotlin.coroutines.cancellation.CancellationException) throw err
                    // 拼接图识别失败不代表单张也失败（比如长图超出识别模型的最佳尺寸）
                    warnings += "拼接图识别失败，改为逐张识别：${err.message ?: err.javaClass.simpleName}"
                } finally {
                    stitched.recycle()
                }
            }
        } finally {
            bitmaps.forEach { runCatching { it.recycle() } }
        }

        val parsed = images.mapNotNull { bytes ->
            catchingCancellable { filePipeline.parseFileBytes(bytes) }
                .onFailure { warnings += "逐张解析失败：${it.message ?: it.javaClass.simpleName}" }
                .getOrNull()
        }
        if (parsed.isEmpty()) error("没有可识别的图片")
        val merged = DraftMerger.merge(parsed)
        return if (warnings.isEmpty()) merged
        else merged.copy(warnings = merged.warnings + warnings.map { DraftWarning(0, it) })
    }

    /**
     * 把多张截图纵向拼成一张；不可行（超出内存上限 / 任何异常）返回 null。
     *
     * 不同设备 / 缩放 / DPI 的截图宽度各异，这里不再要求同宽：统一取第一张的宽度作为画布宽度，
     * 其余图按「宽等比缩放」（高度按同比例，避免拉伸变形）后再估重叠。
     * 先把所有图缩到公共宽度再建签名，降采样步长即一致，重叠行数可以统一乘 8 换回原图行。
     *
     * 拼接只做「裁掉与上一张重叠的头部」这一件事，不做横向几何对齐：拍摄角度不同导致的
     * 横向错位会被平均灰度差直接拒掉，宁可回落也不产生一张糊掉的图。
     */
    private fun stitch(bitmaps: List<Bitmap>, warnings: MutableList<String>): Bitmap? {
        val targetW = bitmaps.first().width
        if (targetW <= 0) return null

        // 缩放副本需要我们自己回收；与原图同宽时直接复用原引用（由调用方负责回收）
        val scaled = ArrayList<Bitmap>(bitmaps.size)
        try {
            for (b in bitmaps) {
                if (b.width == targetW) {
                    scaled += b
                } else {
                    // 高度按 width 比例缩放，保持画面纵横比不变形
                    val h = (b.height.toLong() * targetW / b.width).toInt().coerceAtLeast(1)
                    scaled += Bitmap.createScaledBitmap(b, targetW, h, true)
                }
            }

            // 1/8 降采样只需要「每行的灰度形态」：原图 1080×2400 降到 135×300，
            // 单张 getPixel 调用量从 260 万降到 4 万，9 张图也不会在主线程外卡住。
            // 这里对已缩放到 targetW 的图建 profile，各图宽度一致 → 步长一致。
            val profiles = scaled.map { b ->
                val step = 8
                val w = (b.width + step - 1) / step
                val h = (b.height + step - 1) / step
                val px = IntArray(w * h)
                for (y in 0 until h) {
                    val sy = minOf(y * step, b.height - 1)
                    for (x in 0 until w) {
                        px[y * w + x] = b.getPixel(minOf(x * step, b.width - 1), sy)
                    }
                }
                ScreenshotStitcher.profile(px, w, h)
            }

            val cropTop = IntArray(scaled.size)
            var totalHeight = 0L
            for (i in scaled.indices) {
                val overlapRows = if (i == 0) 0
                else ScreenshotStitcher.estimateOverlap(profiles[i - 1], profiles[i])
                // 重叠量是 1/8 降采样坐标，换回缩放图坐标乘 8；至少留 1 行，否则这张图会被裁没。
                //
                // 试过「接缝多留 12 行保护」：实测更差 —— 重复区会干扰下游表格重建，
                // 13 条里冒出 4 条 RED（同一门课被判冲突），比精确裁剪的 9 绿 2 黄更糟。
                // 所以保持精确裁剪；接缝偶尔切穿文字产生的乱码条目由字段分降级成黄条，
                // 校对页不默认勾选，符合「不确定就标记待复核」的口径。
                cropTop[i] = if (overlapRows > 0) {
                    (overlapRows * 8).coerceIn(0, scaled[i].height - 1)
                } else 0
                totalHeight += (scaled[i].height - cropTop[i]).toLong()
                if (totalHeight > ImportRepository.MAX_STITCH_HEIGHT) {
                    warnings += "截图总高度超出上限，无法拼接"
                    return null
                }
            }
            if (targetW.toLong() * totalHeight > ImportRepository.MAX_STITCH_PIXELS) {
                warnings += "截图总像素超出上限，无法拼接（内存不足时会崩溃）"
                return null
            }

            val out = Bitmap.createBitmap(targetW, totalHeight.toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            var y = 0
            for (i in scaled.indices) {
                val b = scaled[i]
                val srcTop = cropTop[i]
                val h = b.height - srcTop
                canvas.drawBitmap(
                    b,
                    Rect(0, srcTop, b.width, b.height),
                    Rect(0, y, targetW, y + h),
                    null
                )
                y += h
            }
            return out
        } finally {
            // 只回收本次为「统一宽度」新建的缩放副本，原图仍归调用方
            for (i in scaled.indices) {
                if (scaled[i] !== bitmaps[i]) runCatching { scaled[i].recycle() }
            }
        }
    }
}