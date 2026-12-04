package com.kexi.timetable.importer.ocr

import android.content.Context
import android.graphics.Bitmap
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import com.kexi.timetable.importer.parser.OcrBlock
import kotlin.math.roundToInt

/**
 * 本地 OCR：PP-OCR 检测 + 识别，跑在 ONNX Runtime 上，**完全离线**。
 *
 * ## 为什么要有这个
 *
 * 原来的 ML Kit bundled 版靠一个 `libmlkit_google_ocr_pipeline.so` 撑起来，
 * 光这一个文件就 39.13 MB（四个 ABI 加起来），占整个 APK 的 83%。
 * 换成这里的 2 个模型 + ORT mobile 后，体积从 39 MB 降到约 11 MB，
 * 且不依赖 GMS、不联网、国产机可用。
 *
 * ## 模型与体积（实测，非估算）
 *
 * ```
 * PP-OCRv6 det tiny（.ort）  1.97 MB
 * PP-OCRv6 rec tiny（.ort）  4.56 MB
 * 字典 ppocrv6_dict          27 KB（6904 字）
 * ORT mobile 1.18.0          arm64 3.56 + 0.73 = 4.29 MB
 * ```
 *
 * ## 为什么用完整版而不是 `onnxruntime-mobile`
 *
 * 移动版每个 ABI 只有 4MB（完整版 17MB），本来是最优选择，但**实测不可用**：
 * 它是极简裁剪构建，逐层报缺算子 ——
 * 先 `MaxPool(11)`，换掉模型后变成 `BatchNormalization(9)`。
 * 真实 OCR 模型（PP-OCRv4/v5/v6 全部）都离不开 BN 与池化，
 * 这条路只能放弃。四个 ABI 全打是 71MB，所以改用 ABI 收窄（见 build.gradle.kts）。
 *
 * ## 为什么不用量化模型
 *
 * 实测过动态 int8 与静态 QDQ 两版，体积能压到约 1/4，但**精度不合格**：
 * 同一张课表截图，FP32 认出 56 行，量化后只剩 38~42 行，课程名出现
 * 「数结构」「率论与数理统计」「線性代数」这类错字。文字漏检直接等于课程丢失，
 * 不能为了省几 MB 换掉可用的导入功能。
 */
class PpOcrEngine(private val modelDir: File) {

    /** 最近一次加载失败的原因（成功时为空）。诊断用，不影响功能。 */
    @Volatile
    var loadError: String? = null
        private set

    companion object {
        const val DET_FILE = "ppocr_det.onnx"
        const val REC_FILE = "ppocr_rec.onnx"
        const val DICT_FILE = "ppocr_dict.txt"

        /** 识别置信度低于此值直接丢弃：课表上的导师名、教室号短，容易出噪声。 */
        const val MIN_SCORE = 0.5f

        /**
         * 把 assets 里的模型解到 filesDir，返回失败原因（成功返回 null）。
         *
         * 为什么要解出来：`OrtSession` 要的是**真实文件路径**，assets 里的东西
         * 只能通过 AssetManager 读流，没有路径。
         *
         * 为什么要返回原因而不是 Boolean：上一版用 `runCatching{}` 静默吞掉，
         * 结果只看到「模型没能加载」，磁盘满 / 资源缺失 / 权限问题全都分不出来。
         *
         * ## 为什么还要比对大小
         *
         * 只判断「文件存在」是错的：换模型版本后（比如 v6 → v4），旧文件还在，
         * 判断就会跳过拷贝，继续用旧模型 —— 实测表现为「换了模型但报的还是
         * 旧模型的错」，排查时极容易走错方向。这里比对字节数，
         * assets 与磁盘不一致就重拷。
         */
        fun installFromAssets(context: Context, dir: File): String? {
            val names = listOf(DET_FILE, REC_FILE, DICT_FILE)
            return try {
                dir.mkdirs()
                for (name in names) {
                    val target = File(dir, name)
                    val assetPath = "ocr/$name"
                    // 取长度优先用 openFd：三个文件都在 `noCompress` 里（Stored），
                    // 且 qc/check_ocr_assets.py 打包后会校验；openFd 失败时退回 readBytes。
                    //
                    // 为什么要兜底：历史上 aapt 曾把 `ppocr_dict.txt` 压成 deflate，
                    // 而 openFd 只能打开 Stored 条目 —— 于是两个 .onnx 都拿到了长度、
                    // 只有字典缺失，错误还被本函数的 catch 吞成一句字符串，
                    // debug 包（不裁剪资源）完全正常、只在 release 包上炸。
                    // 兜底兜住的正是这种「资源被重新压缩」的回归。
                    //
                    // 为什么不直接用 readBytes：为了量一个 4.5MB 模型的长度把它整个读进
                    // 内存，等于每次进程首次 OCR 前白白多一次 6.3MB 的临时分配。
                    val assetLen = runCatching { context.assets.openFd(assetPath).use { it.length } }
                        .getOrElse { context.assets.open(assetPath).use { it.readBytes().size.toLong() } }
                    if (target.length() == assetLen && assetLen > 0L) continue
                    context.assets.open(assetPath).use { input ->
                        target.outputStream().use { input.copyTo(it) }
                    }
                }
                val missing = names.firstOrNull { File(dir, it).length() <= 0L }
                if (missing != null) "解包后 $missing 为空" else null
            } catch (e: Exception) {
                // 只吞 Exception：OutOfMemoryError / StackOverflowError 这类
                // Error 必须继续上抛，吞掉会让进程处于未知状态。
                "${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }

    private var env: OrtEnvironment? = null
    private var det: OrtSession? = null
    private var rec: OrtSession? = null
    private var chars: List<String> = emptyList()

    private val closed = AtomicBoolean(false)

    val isReady: Boolean
        get() = det != null && rec != null && chars.isNotEmpty()

    /** 懒加载：模型加载要几百毫秒，不该压在启动路径上。 */
    @Synchronized
    fun load(): Boolean {
        if (isReady) return true
        if (closed.get()) return false
        val detModel = File(modelDir, DET_FILE)
        val recModel = File(modelDir, REC_FILE)
        val dict = File(modelDir, DICT_FILE)
        if (!detModel.exists() || !recModel.exists() || !dict.exists()) return false

        return try {
            val e = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                // 不用移动版执行器：完整构建的 CPU kernel 已覆盖全部算子，
                // 加 EP 反而会在低端机上引入 NNAPI 兼容问题。

            }
            env = e
            det = e.createSession(detModel.absolutePath, opts)
            rec = e.createSession(recModel.absolutePath, opts)
            // CTC 字典：index 0 是 blank，末尾补一个空格（PP-OCR 的约定）
            chars = listOf(" ") + dict.readLines().map { it.trimEnd('\r') }
            isReady
        } catch (e: Exception) {
            // 保留异常：吞掉会让上层只看到「模型没能加载」，
            // 而真实原因可能是 ORT 版本不认模型的 opset、内存不足、文件被截断。
            // 这个字段只用于诊断，不影响功能。
            // 只接 Exception（OrtException 属于它），Error 继续上抛。
            loadError = "${e.javaClass.simpleName}: ${e.message}"
            false
        }
    }

    @Synchronized
    fun close() {
        closed.set(true)
        runCatching { det?.close() }
        runCatching { rec?.close() }
        det = null
        rec = null
        // OrtEnvironment 是进程级单例，不 close（官方文档也建议保留）
        env = null
    }

    /**
     * 位图 → 文本块。
     *
     * 两步：检测出文本框 → 逐框识别。坐标按原图尺寸返回，
     * 与 ML Kit 那条路的 `OcrBlock` 完全一致，下游 `OcrTableParser` 不用改。
     */
    fun recognize(bitmap: Bitmap): List<OcrBlock> {
        if (!load()) return emptyList()
        val env = this.env ?: return emptyList()
        val det = this.det ?: return emptyList()
        val rec = this.rec ?: return emptyList()

        val (inputW, inputH) = PpOcrPostProcess.detInputSize(bitmap.width, bitmap.height)
        val scaleX = bitmap.width.toFloat() / inputW
        val scaleY = bitmap.height.toFloat() / inputH

        // ── 检测 ──
        val boxes = runCatching {
            val data = PpOcrPostProcess.toDetTensor(bitmap, inputW, inputH)
            val shape = longArrayOf(1, 3, inputH.toLong(), inputW.toLong())
            OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { tensor ->
                det.run(mapOf(det.inputNames.first() to tensor)).use { result ->
                    val out = result[0] as OnnxTensor
                    val info = out.info as ai.onnxruntime.TensorInfo
                    val dims = info.shape
                    // 输出是 1×1×H×W
                    val ow = dims[dims.size - 1].toInt()
                    val oh = dims[dims.size - 2].toInt()
                    val buf = out.floatBuffer
                    val prob = FloatArray(ow * oh)
                    buf.get(prob)
                    PpOcrPostProcess.boxesFromProbMap(prob, ow, oh, scaleX, scaleY)
                }
            }
        }.getOrElse { emptyList() }

        if (boxes.isEmpty()) return emptyList()

        // ── 识别 ──
        val out = ArrayList<OcrBlock>(boxes.size)
        for (box in boxes) {
            val crop = PpOcrPostProcess.crop(bitmap, box) ?: continue
            try {
                val (text, score) = recognizeOne(env, rec, crop)
                if (text.isNotBlank() && score >= MIN_SCORE) {
                    out += OcrBlock(
                        text = text,
                        left = box.left.roundToInt(),
                        top = box.top.roundToInt(),
                        right = box.right.roundToInt(),
                        bottom = box.bottom.roundToInt()
                    )
                }
            } finally {
                crop.recycle()
            }
        }
        return out
    }

    private fun recognizeOne(
        env: OrtEnvironment,
        rec: OrtSession,
        crop: Bitmap
    ): Pair<String, Float> {
        val (data, w, h) = PpOcrPostProcess.toRecTensor(crop)
        val shape = longArrayOf(1, 3, h.toLong(), w.toLong())
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { tensor ->
            rec.run(mapOf(rec.inputNames.first() to tensor)).use { result ->
                val out = result[0] as OnnxTensor
                val info = out.info as ai.onnxruntime.TensorInfo
                val dims = info.shape
                val steps = dims[dims.size - 2].toInt()
                val classes = dims[dims.size - 1].toInt()
                val buf = out.floatBuffer
                val logits = FloatArray(steps * classes)
                buf.get(logits)
                // PP-OCR 输出的已经是 softmax 后的概率（模型里带 Softmax 节点），
                // 但 argmax 与置信度取法相同，这里不再重复归一化。
                PpOcrPostProcess.ctcDecode(logits, steps, classes, chars)
            }
        }
    }
}