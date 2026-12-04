package com.kexi.timetable.importer

import android.content.Context
import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.importer.rule.RulePack
import com.kexi.timetable.importer.rule.RulePackRegistry

/** 落库结果。 */
data class ImportCommitResult(
    val batchId: Long,
    val courseCount: Int,
    val slotCount: Int,
    val skipped: Int
) {
    fun message(): String = "✓ 已导入 $courseCount 门课（$slotCount 个时段）" +
        if (skipped > 0) "，跳过 $skipped 条" else ""
}

/**
 * 导入编排 + 格式分发。
 *
 * 整个流程只有三段：**分发 → 解析 → 落库**。解析器与 UI 完全解耦，
 * 加一个新格式只要写一个 `canParse` + `parse` 并塞进解析器链。
 *
 * 分发顺序（照「下一节」）：HTML → ICS → 解析器链（分享文本 / WakeUp CSV / 通用 CSV）。
 * 字节入口按魔数判定：ZIP(docx) → OLE2(老 doc) → %PDF → 图片。
 *
 * 具体职责已按单一职责拆到 [FormatRouter]（字节 → 格式）、[OcrScheduleBuilder]
 * （文字块 → 草稿）、[DraftConfirmer]（草稿 → 落库计划），以及三条入口管线：
 * [ImportTextPipeline]（文本）、[ImportImagePipeline]（截图拼接/识别）、
 * [ImportFilePipeline]（文件魔数路由）。本类只保留编排与对外的稳定门面，
 * public 方法签名与 companion 常量一个不删，内部全部委托。
 */
class ImportRepository(
    private val context: Context,
    private val repo: KexiRepository
) {

    private val builder = OcrScheduleBuilder(context, repo)
    private val confirmer = DraftConfirmer(repo)
    private val textPipeline = ImportTextPipeline(context, repo, builder)
    private val filePipeline = ImportFilePipeline(context, repo, builder, textPipeline)
    private val imagePipeline = ImportImagePipeline(context, repo, builder, filePipeline)

    companion object {
        /**
         * 文本类上限（CSV / HTML / ics / 分享文本）。2MB 文本已经是几万行课表。
         */
        const val MAX_BYTES = 2048 * 1024

        /**
         * ZIP 家族（docx / xlsx）上限。
         *
         * 实测：教务系统导出的 xlsx 常带校徽、截图、多张工作表，包体几 MB 到几十 MB，
         * 而真正的课表只是 xl/worksheets 下那几个 sheet XML 里几十 KB 的文字。
         * 用文本的 2MB 上限去卡它，用户会看到「文件过大」而完全不知道该怎么办
         * （这份表本来就没法「拆分」）。
         */
        const val MAX_ZIP_BYTES = 40 * 1024 * 1024

        /** 二进制类（PDF 扫描件 / 图片）上限。多页 300dpi 扫描件会到十几 MB。 */
        const val MAX_BINARY_BYTES = 16 * 1024 * 1024

        /**
         * 拼接图的高度上限（规范要求）。
         *
         * 按行计 800 万几乎不可达，单靠它挡不住内存峰值；真正起作用的是下面的
         * [MAX_STITCH_PIXELS]（面积）。两个都留着：高度是需求里写死的约束，
         * 面积是防止 ARGB_8888 的 allocate 直接 OOM 的实际闸门。
         */
        const val MAX_STITCH_HEIGHT = 8_000_000

        /**
         * 拼接图的总像素上限（宽 × 总高）。
         *
         * ARGB_8888 下 8M 像素 ≈ 32MB，再加上源图与 OCR 输入，低端机已接近临界。
         * 超过就放弃拼接、回到「逐张识别 + 结构化合并」—— 结果同样正确，只是慢一点。
         */
        const val MAX_STITCH_PIXELS = 8_000_000

        /**
         * 按魔数给出该文件的上限（实现见 [FormatRouter.limitFor]）。
         *
         * 保留在 companion 里是因为外部（导入前的体积预检）一直引用这里；
         * 判定逻辑本身与课表无关，已搬到 [FormatRouter]。
         */
        fun limitFor(head: ByteArray, fallback: Int = MAX_BYTES): Int =
            FormatRouter.limitFor(head, fallback)

        const val SOURCE_OCR_IMG = "OCR_IMG"
        const val SOURCE_PDF = "PDF"
        const val SOURCE_DOCX = "DOCX"
        const val SOURCE_XLSX = "XLSX"
        const val SOURCE_HTML = "HTML"
        const val SOURCE_ICS = "ICS"
        const val SOURCE_CSV = "CSV"
        const val SOURCE_SEMANTIC = "SEMANTIC_TEXT"
        const val SOURCE_WAKEUP_CSV = "CSV_WAKEUP"
        const val SOURCE_SHARE_TEXT = "SHARE_TEXT"
        const val SOURCE_PASTE = "PASTE"
    }

    /**
     * 每次解析都重新读取当前学期/课表/节次/词典，不缓存（实现见 [loadEnv]）。
     */
    private suspend fun env(): Env = repo.loadEnv()

    // ---------------- 文本入口 ----------------

    /**
     * 文本入口。
     *
     * [pack] 默认按正文表头关键词路由（[RulePackRegistry.detect]）：命中正方/强智等
     * 已知教务系统就带上它自己的字段标签/别名/节次写法，未命中回落 [RulePack.GENERAL]。
     * 直接粘贴文本的调用方无需传参，行为与默认包一致。
     */
    suspend fun parseTextContent(
        content: String,
        pack: RulePack = RulePackRegistry.detect(content)
    ): ParsedSchedule = textPipeline.parseTextContent(content, pack)

    // ---------------- 字节入口 ----------------

    /**
     * 多张截图导入：先尝试图像层拼接去重（重叠区只识别一次），
     * 拼接不可行时回落「逐张解析 + 结构化合并」。
     */
    suspend fun parseImagesBytes(images: List<ByteArray>): ParsedSchedule =
        imagePipeline.parseImagesBytes(images)

    suspend fun parseFileBytes(bytes: ByteArray, fileName: String = ""): ParsedSchedule =
        filePipeline.parseFileBytes(bytes, fileName)

    /**
     * 文本解码（实现见 [FormatRouter.decodeText]）：**先 GBK，能解出「课程名称」就用；否则 UTF-8**。
     *
     * 中文 Excel 导出的 CSV 默认就是 GBK，用 UTF-8 读会全是乱码。
     * 这个策略和 WakeUp课程表 一致。
     */
    fun decodeText(bytes: ByteArray): String = filePipeline.decodeText(bytes)

    // ---------------- 落库 ----------------

    /**
     * 落库：同名课合并成一门（教师/教室差异落到 slot 覆盖上），
     * 记录一个导入批次，之后可以整批撤销。
     *
     * 冲突检查与合并规划在 [DraftConfirmer.prepare]；提交必须走
     * repo.commitImportBatch —— 批次与课程在同一个事务里，不能退回逐门提交。
     */
    suspend fun confirm(
        schedule: ParsedSchedule,
        selected: Set<Int>,
        /**
         * 调试入口用：允许写入重叠数据，用来复现「旧版本留下的重叠课表」。
         * 正式链路永远是 false —— 同一时段只允许一门课。
         */
        allowConflicts: Boolean = false
    ): ImportCommitResult {
        val prepared = confirmer.prepare(schedule, selected, allowConflicts)
        val batchId = repo.commitImportBatch(
            source = schedule.source.ifBlank { SOURCE_PASTE },
            courseCount = prepared.courseCount,
            courses = prepared.planned
        )
        return ImportCommitResult(
            batchId = batchId,
            courseCount = prepared.courseCount,
            slotCount = prepared.slotCount,
            skipped = prepared.skipped
        )
    }

    suspend fun undo(batchId: Long) = confirmer.undo(batchId)
}