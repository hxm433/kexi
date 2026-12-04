package com.kexi.timetable.importer

import android.content.Context
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.importer.parser.DocxParser
import com.kexi.timetable.importer.parser.GridExtract
import com.kexi.timetable.importer.parser.TableGridParser
import com.kexi.timetable.importer.rule.RulePackRegistry

/**
 * 文件入口管线：字节 → 魔数路由 → 对应解析器 / OCR / 文本回落。
 *
 * 字节入口按魔数判定：ZIP(docx) → OLE2(老 doc) → %PDF → 图片。
 * 只有走到最后的文本分支才做规则包路由（只看前 4KB）。
 */
internal class ImportFilePipeline(
    private val context: Context,
    private val repo: KexiRepository,
    private val builder: OcrScheduleBuilder,
    private val textPipeline: ImportTextPipeline
) {

    suspend fun parseFileBytes(bytes: ByteArray, fileName: String = ""): ParsedSchedule {
        if (bytes.isEmpty()) error("文件是空的")
        val limit = ImportRepository.limitFor(bytes)
        if (bytes.size > limit) {
            error(
                "文件过大（${bytes.size / (1024 * 1024)}MB，上限 ${limit / (1024 * 1024)}MB），" +
                    "请只保留课表所在的那一页/那一张表再试"
            )
        }
        val e = repo.loadEnv()

        // ZIP 家族：docx 与 xlsx 都是 zip，靠内部结构区分
        if (bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            val isDocx = FormatRouter.containsEntry(bytes, "word/document.xml")
            // xlsx 的表名不保证是 sheet1.xml，判断目录即可
            val isXlsx = FormatRouter.containsEntry(bytes, "xl/workbook.xml") ||
                FormatRouter.containsEntry(bytes, "xl/worksheets/sheet1.xml")
            when {
                isDocx -> {
                    val r = DocxParser(e.totalWeeks, e.maxSection, e.scheme).parse(bytes)
                    if (r.isEmpty) error("docx 里没有解析出课程，请确认课表是表格形式")
                    return builder.finalize(r.copy(source = ImportRepository.SOURCE_DOCX), e)
                }
                isXlsx -> {
                    val grid = GridExtract.fromXlsx(bytes)
                    if (grid.isEmpty()) error("xlsx 里没有读到表格，请确认课表在第一张工作表")
                    val r = TableGridParser(e.totalWeeks, e.maxSection, e.scheme).parse(grid)
                    if (r.isEmpty) error("xlsx 里没有解析出课程，请确认课表是「星期 × 节次」的表格")
                    return builder.finalize(r.copy(source = ImportRepository.SOURCE_XLSX), e)
                }
                else -> error(
                    "这是个 zip 文件，但既不是 docx（缺 word/document.xml）" +
                        "也不是 xlsx（缺 xl/ 目录）。请确认文件没有损坏。"
                )
            }
        }

        // OLE2 → 老式 doc
        if (bytes.size >= 4 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()
        ) {
            error("老式 .doc 格式不支持：请在 Word/WPS 里「另存为 .docx」后重试")
        }

        // PDF：文字层优先，但**文字层可能只有字、没有列信息**
        // （Type0 子集字体 / 旋转表格常见：整页被压成一列，38 门课全落在同一格）。
        // 这种「能抽出字但结构崩了」的情况必须改走逐页渲染 + OCR。
        //
        // 识别按「代价从低到高」短路：
        //   文字层（0 次渲染）→ 整页 OCR（1 次）→ 按列 OCR（1 + 每列 1 次 ≈ 8 次）。
        // 只要前一步的结构站得住就直接返回，省掉后面几秒的识别。
        val engine = OcrEngine(context)
        if (engine.isPdf(bytes)) {
            val warnings = ArrayList<String>()
            val textBlocks = engine.textLayerOf(bytes)
            var best: ParsedSchedule? = null
            if (textBlocks.size >= 8) {
                best = catchingCancellable {
                    builder.ocrToSchedule(textBlocks, warnings, ImportRepository.SOURCE_PDF, e)
                }.getOrNull()
                // 文字层已经给出可用结构：最短路径，后面几次渲染全部省掉
                if (best != null && !builder.structureBroken(best.drafts)) return best
            }

            // 整页 OCR 先行（1 次）：文字层缺列（或不达标）时，先看整页能不能拼出结构。
            // 整页不可用时才付出按列识别的代价（每列一次渲染，实测 ≈4s）。
            val wholeWarnings = ArrayList<String>()
            val wholeBlocks = try {
                engine.renderPdf(bytes, wholeWarnings)
            } catch (err: kotlin.coroutines.cancellation.CancellationException) {
                throw err
            } catch (err: Exception) {
                // 只吞 Exception：Error 继续上抛（吞掉会让进程处于未知状态）
                wholeWarnings += "整页识别失败，改用分列识别：${err.message ?: err.javaClass.simpleName}"
                emptyList()
            }
            val whole = if (wholeBlocks.isEmpty()) null
            else catchingCancellable {
                builder.ocrToSchedule(wholeBlocks, wholeWarnings, ImportRepository.SOURCE_PDF, e)
            }.getOrNull()
            if (whole != null && !builder.structureBroken(whole.drafts)) {
                // 整页阶段与文字层阶段的提示都要留下，别只回一句「识别成功」
                return whole.copy(warnings = whole.warnings + warnings.map { DraftWarning(0, it) })
            }

            // 整页也不达标 → 才走分列（原逻辑不变，并与文字层结果按 quality 取优）
            val w2 = ArrayList<String>(warnings)
            w2 += wholeWarnings
            w2 += "ℹ PDF 文字层缺表格列信息，已改用逐页识别（较慢，结果更准）"
            val ocrBlocks = engine.recognizePdfByColumns(bytes, w2)
            val alt = if (ocrBlocks.isEmpty()) null
            else catchingCancellable {
                builder.ocrToSchedule(ocrBlocks, w2, ImportRepository.SOURCE_PDF, e)
            }.getOrNull()
            if (alt != null && (best == null || builder.quality(alt.drafts) >= builder.quality(best.drafts))) {
                return alt
            }
            if (best == null) return alt ?: error("PDF 里既没有文字层也识别不出文字")
            return best!!
        }

        // 能解码成图片 → OCR
        if (isImage(bytes)) {
            val warnings = ArrayList<String>()
            val blocks = engine.recognizeImage(bytes, warnings)
            return builder.ocrToSchedule(blocks, warnings, ImportRepository.SOURCE_OCR_IMG, e)
        }

        // 剩下的都当文本：HTML / CSV / ics / 分享文本 / 粘贴
        //
        // 只有走到这里才做规则包路由：PDF / 图片分支已在上面返回，无法可靠读表头，
        // 一律走 GENERAL。文本类只看前 4KB —— 教务系统的特征串（正方/强智/表头）
        // 一定出现在文档开头，没必要为检测扫完整份文件。
        val text = decodeText(bytes)
        if (text.isBlank()) error("文件内容为空或不是可识别的文本")
        val pack = RulePackRegistry.detect(text.take(4096))
        return textPipeline.parseTextContent(text, pack)
    }

    private fun isImage(bytes: ByteArray): Boolean = FormatRouter.isImage(bytes)

    /**
     * 文本解码（实现见 [FormatRouter.decodeText]）：**先 GBK，能解出「课程名称」就用；否则 UTF-8**。
     *
     * 中文 Excel 导出的 CSV 默认就是 GBK，用 UTF-8 读会全是乱码。
     * 这个策略和 WakeUp课程表 一致。
     */
    fun decodeText(bytes: ByteArray): String = FormatRouter.decodeText(bytes)
}