package com.kexi.timetable.importer

import android.content.Context
import com.kexi.timetable.importer.parser.OcrBlock
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlin.coroutines.cancellation.CancellationException

/**
 * PDF **文字层**抽取：直接读文字和坐标，不走 OCR。
 *
 * 电子版课表（教务系统导出的那种）都有文字层，读文字比「渲染成图再识别」又快又准，
 * 也不受分辨率影响。只有扫描件/图片型 PDF 才回落到 OCR。
 *
 * 输出和 [OcrEngine] 同构（带包围盒的文本块），所以网格重建完全复用。
 */
object PdfTextEngine {

    @Volatile private var inited = false

    private fun ensureInit(context: Context) {
        if (inited) return
        synchronized(this) {
            if (inited) return
            runCatching { PDFBoxResourceLoader.init(context.applicationContext) }
            inited = true
        }
    }

    private data class Item(
        val page: Int,
        val l: Float,
        val t: Float,
        val r: Float,
        val b: Float,
        val text: String
    )

    /**
     * 页间竖向间隔（像素）。
     *
     * 必须大于下游的聚行/断格阈值（`OcrTableParser` 的 1.6×中位行高，约 20px），
     * 否则上一页最后一格与下一页第一行会被当成同一行/同一格。
     */
    private const val PAGE_GAP = 40f

    /** @return 文本块；PDF 没有文字层时返回空表 */
    fun extract(context: Context, bytes: ByteArray): List<OcrBlock> {
        ensureInit(context)
        val raw = ArrayList<Item>()
        var doc: PDDocument? = null
        try {
            doc = PDDocument.load(bytes)
            val stripper = object : PDFTextStripper() {
                /**
                 * **按行出块**，不要拆成单字再聚类。
                 *
                 * writeString 收到的 text 已经是这一行的正确顺序；之前逐字收集再按 (top,left)
                 * 重排，遇到旋转页面会把不同列的字符交错在一起（「何先茂课表」被塞进
                 * 教学班号中间）。这里直接取整行文本 + 所有字的外接框。
                 */
                override fun writeString(text: String, textPositions: List<TextPosition>) {
                    if (textPositions.isEmpty()) return
                    // PDF 的一「行」可能横跨两列（表格线看不见）。按字符间距切开：
                    // 相邻字的空隙超过 2.5 倍字宽，就认为换了一列。
                    val buf = StringBuilder()
                    var l = 0f
                    var r = 0f
                    var t0 = 0f
                    var b = 0f
                    var prevRight = -Float.MAX_VALUE

                    fun flush() {
                        val s = buf.toString().trim()
                        if (s.isNotEmpty()) {
                            raw += Item(getCurrentPageNo(), l, t0, maxOf(r, l + 1f), maxOf(b, t0 + 1f), s)
                        }
                        buf.setLength(0)
                        prevRight = -Float.MAX_VALUE
                    }

                    for (tp in textPositions) {
                        val ch = tp.unicode ?: continue
                        val x = tp.xDirAdj
                        val w = tp.widthDirAdj.coerceAtLeast(1f)
                        val gap = x - prevRight
                        val split = buf.isNotEmpty() && gap > w * 2.5f
                        if (split) flush()
                        if (ch.isNotBlank()) {
                            if (buf.isEmpty()) {
                                l = x; t0 = tp.yDirAdj - tp.heightDir; r = x + w; b = tp.yDirAdj
                            }
                            buf.append(ch)
                            r = maxOf(r, x + w)
                            t0 = minOf(t0, tp.yDirAdj - tp.heightDir)
                            b = maxOf(b, tp.yDirAdj)
                        }
                        prevRight = x + w
                    }
                    flush()
                }
            }
            stripper.sortByPosition = true
            stripper.getText(doc)
        } catch (e: CancellationException) {
            // 取消必须穿透。否则界面已关闭、调用方仍在等这个「空结果」。
            throw e
        } catch (e: Throwable) {
            return emptyList()
        } finally {
            runCatching { doc?.close() }
        }
        if (raw.size < 4) return emptyList()

        // 多页 PDF 的 y 每页都从 0 开始。直接把各页的行块拼在一起，第二页的行会
        // 落在第一页同列的任意行之间 —— 下游按 y 聚行/断格时两页的课会逐行交织，
        // 表现为「教师/教室串到别的课」（贺世富 3 页课表就是这样错位的）。
        // 这里给每页累加一个竖向偏移，页间留出 [PAGE_GAP]。
        val lastPage = raw.maxOf { it.page }
        val offsets = IntArray(lastPage + 1)
        var acc = 0f
        for (p in 1..lastPage) {
            offsets[p] = acc.toInt()
            val pageItems = raw.filter { it.page == p }
            if (pageItems.isNotEmpty()) acc += pageItems.maxOf { it.b } + PAGE_GAP
        }

        // 行块直接用；坐标已经是「设备空间」的左上/右下
        return raw.map {
            val dy = offsets[it.page]
            OcrBlock(it.text, it.l.toInt(), it.t.toInt() + dy, it.r.toInt(), it.b.toInt() + dy)
        }
    }


}
