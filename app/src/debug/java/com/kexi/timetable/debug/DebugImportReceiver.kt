package com.kexi.timetable.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

import com.kexi.timetable.KexiApp
import com.kexi.timetable.importer.Confidence
import com.kexi.timetable.importer.ImportRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 调试入口：批量跑 assets/fixtures 下的样本，把解析结果打进 logcat。
 *
 * 改解析器时唯一的安全网 —— 每加一条通道/一个容错，都要能一眼看出
 * 「哪份样本从 N 门变成 M 门、置信度怎么变的」。
 *
 * ```
 * adb shell am broadcast -a com.kexi.timetable.DEBUG_IMPORT \
 *   -n com.kexi.timetable/.debug.DebugImportReceiver --es action selftest
 * ```
 */
class DebugImportReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "KEXI_IMPORT"

        /** 崩溃测试用的 action（仅 debug）。 */
        const val ACTION_CRASH_TEST = "com.kexi.timetable.DEBUG_CRASH"
    }

    override fun onReceive(context: Context, intent: Intent) {
        // 崩溃测试入口：用来验证「闪退后能导出日志」这条链路。
        // 只在 debug 包存在，release 里没有这个 receiver。
        //
        // adb shell am broadcast -a com.kexi.timetable.DEBUG_CRASH \
        //   -n com.kexi.timetable/.debug.DebugImportReceiver
        if (intent.action == ACTION_CRASH_TEST) {
            throw IllegalStateException("调试用崩溃：验证崩溃日志能落盘 联系 13800001111")
        }
        val app = context.applicationContext as? KexiApp ?: return
        val repo = app.container.repo
        val importer = ImportRepository(context.applicationContext, repo)
        val pending = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.getStringExtra("action")) {
                    // 先放行广播再跑：23 份样本要几十秒，超过广播的 10 秒限制会 ANR
                    "selftest" -> { runCatching { pending.finish() }; selftest(context, importer, repo) }
                    "import" -> importOne(context, importer, intent.getStringExtra("asset").orEmpty())
                    "dump" -> dump(repo)
                    // 直接跑一次本地 OCR，把检测框与识别文本打进日志。
                    // 换 OCR 引擎后这是唯一能区分「检测没框」与「识别没字」的手段。
                    "ocratest" -> ocratest(context)
                    // 走**完整解析链路**（parseFileBytes）读一个真实文件路径。
                    // 用来复现「用户从相册选图」这条路上的失败，
                    // 绕开文件选择器与 ContentResolver，定位是解析还是读取的问题。
                    "parsefile" -> {
                        val path = intent.getStringExtra("path").orEmpty()
                        val bytes = java.io.File(path).readBytes()
                        Log.i(TAG, "PARSEFILE $path ${bytes.size}B")
                        val schedule = importer.parseFileBytes(bytes, path)
                        Log.i(
                            TAG,
                            "PARSEFILE source=${schedule.source} n=${schedule.drafts.size} " +
                                "G${schedule.greenCount}/Y${schedule.yellowCount}/R${schedule.redCount}"
                        )
                        schedule.drafts.forEach {
                            Log.i(TAG, "  D [${it.confidence}] ${it.name} | ${it.slotText}")
                            it.issues.forEach { i -> Log.w(TAG, "    issue: $i") }
                            if (it.fieldScores.isNotEmpty()) {
                                Log.i(TAG, "    fields " + it.fieldScores.entries.joinToString {
                                    "${it.key}=${String.format("%.2f", it.value.score)}(${it.value.source})"
                                })
                            }
                        }
                        schedule.warnings.forEach { Log.w(TAG, "  W $it") }
                    }
                    // 多张截图走**完整的多图链路**（图像层拼接去重 → 单次 OCR；
                    // 拼接不可行则逐张解析 + 结构化合并）。paths 用英文逗号分隔，
                    // 顺序即用户在相册里的选择顺序（从上到下）。
                    "parsemulti" -> {
                        val paths = intent.getStringExtra("paths").orEmpty()
                            .split(',').map { it.trim() }.filter { it.isNotBlank() }
                        val images = paths.map { java.io.File(it).readBytes() }
                        Log.i(TAG, "PARSEMULTI files=${images.size} bytes=${images.sumOf { it.size }}")
                        val schedule = importer.parseImagesBytes(images)
                        Log.i(
                            TAG,
                            "PARSEMULTI source=${schedule.source} n=${schedule.drafts.size} " +
                                "G${schedule.greenCount}/Y${schedule.yellowCount}/R${schedule.redCount}"
                        )
                        schedule.drafts.forEach {
                            Log.i(TAG, "  D [${it.confidence}] ${it.name} | ${it.slotText}")
                            it.issues.forEach { i -> Log.w(TAG, "    issue: $i") }
                            if (it.fieldScores.isNotEmpty()) {
                                Log.i(TAG, "    fields " + it.fieldScores.entries.joinToString {
                                    "${it.key}=${String.format("%.2f", it.value.score)}(${it.value.source})"
                                })
                            }
                        }
                        schedule.warnings.forEach { Log.w(TAG, "  W $it") }
                    }
                    // 备份「写出去 → 读回来 → 覆盖式恢复」整条链在真库上跑一遍
                    "backup" -> backupRoundTrip(context, repo)
                    // 把 PDF 每页渲染成 PNG 存到 files/pdfpages/，方便人工看版式
                    "renderpdf" -> renderPdf(context, intent.getStringExtra("asset").orEmpty())
                    // dump OCR/文字层的文本块坐标，用来调表格重建的阈值
                    "blocks" -> dumpBlocks(context, intent.getStringExtra("asset").orEmpty(),
                        intent.getStringExtra("mode").orEmpty())
                    // 严格导入：走**正式链路**的冲突校验（allowConflicts=false），
                    // 用来验证「导入与已有课表冲突 → 阻止保存」
                    "importstrict" -> {
                        val asset = intent.getStringExtra("asset").orEmpty()
                        val bytes = context.assets.open(asset).use { it.readBytes() }
                        val schedule = importer.parseFileBytes(bytes, asset)
                        val selected = schedule.drafts.indices
                            .filter { schedule.drafts[it].confidence != Confidence.RED }
                            .toSet()
                        try {
                            val result = importer.confirm(schedule, selected, allowConflicts = false)
                            Log.i(TAG, "COMMIT ${result.message()} batch=${result.batchId}")
                        } catch (e: Throwable) {
                            Log.i(TAG, "COMMIT BLOCKED ${e.message}")
                        }
                    }
                    "reset" -> {
                        val sem = repo.currentSemester()
                        val tt = sem?.let { repo.currentTimetable(it.id) }
                        if (tt != null) repo.wipeAll(tt.id)
                        Log.i(TAG, "RESET done")
                    }

                    else -> Log.w(TAG, "unknown action")
                }
            } catch (e: Throwable) {
                Log.e(TAG, "FAIL ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                runCatching { pending.finish() }
            }
        }
    }


    private suspend fun selftest(context: Context, importer: ImportRepository, repo: Any) {
        val names: List<String> = context.assets.list("fixtures")?.sorted() ?: emptyList()
        Log.i(TAG, "SELFTEST start files=${names.size}")
        var total = 0
        for (name in names) {
            val t0 = System.currentTimeMillis()
            try {
                val bytes = context.assets.open("fixtures/$name").use { it.readBytes() }
                val schedule = importer.parseFileBytes(bytes, name)
                val ms = System.currentTimeMillis() - t0
                total += schedule.drafts.size
                Log.i(
                    TAG,
                    "TEST $name | ${schedule.source} | ${ms}ms | courses=${schedule.drafts.size} | " +
                        "G${schedule.greenCount}/Y${schedule.yellowCount}/R${schedule.redCount} | " +
                        "warn=${schedule.warnings.size}"
                )
                schedule.drafts.sortedBy { it.name }.forEach { d ->
                    Log.i(
                        TAG,
                        "   · [${d.confidence}] ${d.name} | ${d.teacher} | ${d.room} | " +
                            "D${d.dayOfWeek} ${d.startSection}-${d.endSection} w[${d.weeksText}]"
                    )
                    d.issues.forEach { Log.w(TAG, "     ? $it") }
                }
                schedule.warnings.forEach { Log.w(TAG, "   ! $it") }
            } catch (e: Throwable) {
                Log.e(TAG, "TEST $name | FAIL ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        Log.i(TAG, "SELFTEST end totalDrafts=$total")
    }

    private suspend fun importOne(context: Context, importer: ImportRepository, asset: String) {
        if (asset.isBlank()) {
            Log.w(TAG, "import 需要 --es asset fixtures/xxx")
            return
        }
        val bytes = context.assets.open(asset).use { it.readBytes() }
        val schedule = importer.parseFileBytes(bytes, asset)
        Log.i(
            TAG,
            "PARSE $asset source=${schedule.source} n=${schedule.drafts.size} " +
                "G${schedule.greenCount}/Y${schedule.yellowCount}/R${schedule.redCount}"
        )
        schedule.drafts.forEach {
            Log.i(TAG, "  draft [${it.confidence}] ${it.name} | ${it.slotText}")
            it.issues.forEach { i -> Log.w(TAG, "    issue: $i") }
        }
        if (schedule.drafts.isEmpty()) return
        val selected = schedule.drafts.indices
            .filter { schedule.drafts[it].confidence != Confidence.RED }
            .toSet()
        // allowConflicts：调试工具要能造出「旧版本留下的重叠课表」来验渲染，
        // 正式链路（ImportViewModel）走默认 false，冲突一律拦下
        val result = importer.confirm(schedule, selected, allowConflicts = true)
        Log.i(TAG, "COMMIT ${result.message()} batch=${result.batchId}")
    }

    private suspend fun dump(repo: com.kexi.timetable.data.repo.KexiRepository) {        val sem = repo.currentSemester()
        val tt = sem?.let { repo.currentTimetable(it.id) }
        if (sem == null || tt == null) {
            Log.i(TAG, "DUMP no semester")
            return
        }
        val courses = repo.coursesOf(tt.id)
        Log.i(TAG, "DUMP start semester=${sem.name} weeks=${sem.totalWeeks} courses=${courses.size}")
        courses.sortedBy { it.course.name }.forEach { c ->
            val slots = c.slots.joinToString(" ; ") { s ->
                "D${s.dayOfWeek} ${s.startSection}-${s.endSection} w[${s.mask.display()}]"
            }
            Log.i(TAG, "   · ${c.course.name} | ${c.course.teacher} | ${c.course.room} | $slots")
        }
        val scheme = repo.schemeFor(tt)
        Log.i(
            TAG,
            "DUMP scheme uniform=${scheme.uniform} count=${scheme.effectiveSlots().count { it.kind == 0 }}"
        )
    }

    private suspend fun dumpBlocks(context: Context, asset: String, mode: String) {
        val bytes = context.assets.open(asset).use { it.readBytes() }
        val engine = com.kexi.timetable.importer.OcrEngine(context)
        val warnings = ArrayList<String>()
        val blocks = if (mode == "text") engine.textLayerOf(bytes) else engine.renderPdf(bytes, warnings)
        Log.i(TAG, "BLOCKS mode=$mode n=${blocks.size} warn=$warnings")
        blocks.sortedWith(compareBy({ it.cy }, { it.left })).take(120).forEach {
            Log.i(TAG, "B ${it.left},${it.top},${it.width}x${it.height} | ${it.text.take(40)}")
        }
    }

    /**
     * 本地 OCR 自检：assets/fixtures 里的图片逐张跑一遍，打印块数与文本。
     *
     * 换引擎（ML Kit → PP-OCR）后，失败可能发生在三个地方：模型没加载、
     * 检测没出框、CTC 解码出空串。这三者在上层都表现为「没识别出文字」，
     * 只能靠这个入口把中间结果打出来区分。
     */
    private suspend fun ocratest(context: Context) {
        val dir = java.io.File(context.filesDir, "ocr")
        val installErr = com.kexi.timetable.importer.ocr.PpOcrEngine.installFromAssets(context, dir)
        Log.i(
            TAG,
            "OCR installErr=$installErr files=" + dir.list()?.joinToString() +
                " det=" + java.io.File(dir, "ppocr_det.onnx").let { it.exists() to it.length() } +
                " rec=" + java.io.File(dir, "ppocr_rec.onnx").let { it.exists() to it.length() } +
                " dict=" + java.io.File(dir, "ppocr_dict.txt").let { it.exists() to it.length() }
        )
        // 直接建引擎实例并显式 load，把 loadError 打出来 ——
        // 上一次就是这里被 runCatching 吞了，只剩「模型没能加载」这一句无从下手。
        val probe = com.kexi.timetable.importer.ocr.PpOcrEngine(dir)
        val ok = probe.load()
        Log.i(TAG, "OCR load=$ok error=${probe.loadError}")

        val names = listOf("22_ocr_clean.png", "23_ocr_photo.jpg")
        val engine = com.kexi.timetable.importer.OcrEngine(context)
        for (name in names) {
            val bmp = context.assets.open("fixtures/$name").use {
                android.graphics.BitmapFactory.decodeStream(it)
            }
            if (bmp == null) {
                Log.e(TAG, "OCR $name decode FAILED")
                continue
            }
            val t0 = System.currentTimeMillis()
            val blocks = runCatching { engine.recognizeBitmap(bmp) }
                .onFailure { Log.e(TAG, "OCR $name THROW ${it.javaClass.simpleName}: ${it.message}") }
                .getOrDefault(emptyList())
            val ms = System.currentTimeMillis() - t0
            Log.i(TAG, "OCR $name ${bmp.width}x${bmp.height} ${ms}ms blocks=${blocks.size}")
            blocks.sortedWith(compareBy({ it.cy }, { it.left })).forEach {
                Log.i(TAG, "  O ${it.left},${it.top} | ${it.text}")
            }
            bmp.recycle()
        }
    }

    private fun renderPdf(context: Context, asset: String) {
        val bytes = context.assets.open(asset).use { it.readBytes() }
        val tmp = java.io.File(context.cacheDir, "render_src.pdf").apply { writeBytes(bytes) }
        val dir = java.io.File(context.filesDir, "pdfpages").apply { mkdirs() }
        android.os.ParcelFileDescriptor.open(tmp, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            android.graphics.pdf.PdfRenderer(pfd).use { r ->
                Log.i(TAG, "RENDERPDF pages=${r.pageCount} size=${r.openPage(0).use { it.width to it.height }}")
                for (i in 0 until r.pageCount) {
                    r.openPage(i).use { page ->
                        val scale = 3
                        val bmp = android.graphics.Bitmap.createBitmap(
                            page.width * scale, page.height * scale,
                            android.graphics.Bitmap.Config.ARGB_8888
                        )
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        java.io.File(dir, "page$i.png").outputStream().use {
                            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                        }
                        Log.i(TAG, "RENDERPDF page$i ${bmp.width}x${bmp.height}")
                        bmp.recycle()
                    }
                }
            }
        }
        Log.i(TAG, "RENDERPDF done -> ${dir.absolutePath}")
    }

    /**
     * 备份全链路自检：导出 → 解析 → 覆盖式恢复 → 再读一遍。
     *
     * 恢复是覆盖式的，写库那侧（Room 外键、id 重映射、日程级联删除）单测覆盖不到，
     * 只能在真库上跑。日志里对比「恢复前 / 恢复后」的四个计数是否一致。
     */
    private suspend fun backupRoundTrip(
        context: Context,
        repo: com.kexi.timetable.data.repo.KexiRepository
    ) {
        val sem = repo.currentSemester()
        val tt = sem?.let { repo.currentTimetable(it.id) }
        if (sem == null || tt == null) {
            Log.w(TAG, "BACKUP no semester")
            return
        }
        val before = Snapshot(
            courses = repo.coursesOf(tt.id),
            events = repo.observeEvents(tt.id).first(),
            exceptions = repo.exceptionsOf(tt.id)
        )
        if (before.courses.isEmpty()) {
            Log.w(TAG, "BACKUP 库里没有课程，先 import 一份样本再跑")
            return
        }
        if (before.events.isEmpty()) {
            repo.addEvent(
                com.kexi.timetable.domain.model.CalendarEvent(
                    timetableId = tt.id, title = "备份自检日程", location = "教三 1F",
                    note = "往返用", dateEpochDay = sem.startEpochDay,
                    startMinute = 18 * 60, endMinute = 19 * 60, done = true
                )
            )
            Log.i(TAG, "BACKUP seeded 1 条日程")
        }
        if (before.exceptions.isEmpty()) {
            val first = before.courses.first()
            repo.addException(
                com.kexi.timetable.domain.model.DayException(
                    timetableId = tt.id, dateEpochDay = sem.startEpochDay,
                    kind = com.kexi.timetable.domain.model.DayException.KIND_MOVE,
                    courseId = first.course.id,
                    courseTimeId = first.slots.firstOrNull()?.id,
                    targetEpochDay = sem.startEpochDay + 2,
                    targetStartSection = 5, targetEndSection = 6,
                    note = "备份自检"
                )
            )
            Log.i(TAG, "BACKUP seeded 1 条调课例外")
        }
        if (before.courses.none { it.course.reminderLead != null }) {
            val c = before.courses.first()
            repo.saveCourse(c.course.copy(reminderLead = 15), c.slots)
            Log.i(TAG, "BACKUP seeded 单课提醒 15 分钟 @ ${c.course.name}")
        }
        val seeded = Snapshot(
            courses = repo.coursesOf(tt.id),
            events = repo.observeEvents(tt.id).first(),
            exceptions = repo.exceptionsOf(tt.id)
        )
        Log.i(TAG, "BACKUP before ${seeded.line()}")

        val json = com.kexi.timetable.data.io.ScheduleIo.writeBackup(
            semesters = listOf(sem),
            timetables = repo.observeTimetables(sem.id).first(),
            schemes = listOf(repo.schemeFor(tt)),
            coursesByTable = mapOf(tt.id to seeded.courses),
            exceptions = seeded.exceptions,
            eventsByTable = mapOf(tt.id to seeded.events)
        )
        val file = java.io.File(context.filesDir, "backup_roundtrip.json").apply { writeText(json) }
        Log.i(TAG, "BACKUP wrote ${json.length}B -> ${file.absolutePath}")

        val payload = com.kexi.timetable.data.io.ScheduleIo.readBackup(json)
        Log.i(
            TAG,
            "BACKUP parsed semesters=${payload.semesters.size} timetables=${payload.timetables.size} " +
                "schemes=${payload.schemes.size} courses=${payload.courses.size} " +
                "slots=${payload.courses.sumOf { it.slots.size }} " +
                "exceptions=${payload.exceptions.size} events=${payload.events.size} " +
                "moved=${payload.exceptions.count { it.targetEpochDay != null }} " +
                "reminders=${payload.courses.count { it.course.reminderLead != null }}"
        )

        val result = repo.restoreBackup(payload)
        Log.i(TAG, "BACKUP restore ${result.message()}")

        val sem2 = repo.currentSemester()
        val tt2 = sem2?.let { repo.currentTimetable(it.id) }
        if (tt2 == null) {
            Log.e(TAG, "BACKUP verify 恢复后找不到课表")
            return
        }
        val after = Snapshot(
            courses = repo.coursesOf(tt2.id),
            events = repo.observeEvents(tt2.id).first(),
            exceptions = repo.exceptionsOf(tt2.id)
        )
        Log.i(TAG, "BACKUP after  ${after.line()}")
        after.events.forEach {
            Log.i(
                TAG,
                "   · event ${it.title} day=${it.dateEpochDay} ${it.startMinute}-${it.endMinute} done=${it.done}"
            )
        }
        after.exceptions.filter { it.targetEpochDay != null }.forEach {
            Log.i(TAG, "   · move day=${it.dateEpochDay} -> ${it.targetEpochDay} ${it.targetStartSection}-${it.targetEndSection}")
        }
        Log.i(TAG, "BACKUP ${if (seeded.sameAs(after)) "OK 一致" else "MISMATCH 前后不一致"}")
    }

    private class Snapshot(
        val courses: List<com.kexi.timetable.domain.schedule.CourseWithSlots>,
        val events: List<com.kexi.timetable.domain.model.CalendarEvent>,
        val exceptions: List<com.kexi.timetable.domain.model.DayException>
    ) {
        fun line(): String =
            "courses=${courses.size} slots=${courses.sumOf { it.slots.size }} " +
                "events=${events.size} exceptions=${exceptions.size} " +
                "reminders=${courses.mapNotNull { it.course.reminderLead }.sorted()} " +
                "moved=${exceptions.count { it.targetEpochDay != null }}"

        /** 只比内容，不比 id —— 恢复会重新分配 id。 */
        fun sameAs(o: Snapshot): Boolean =
            courses.map { it.course.name to it.slots.size }.sortedBy { it.first } ==
                o.courses.map { it.course.name to it.slots.size }.sortedBy { it.first } &&
                courses.flatMap { c -> c.slots.map { c.course.name to it.mask.bits } }.sortedBy { it.first } ==
                o.courses.flatMap { c -> c.slots.map { c.course.name to it.mask.bits } }.sortedBy { it.first } &&
                courses.mapNotNull { it.course.reminderLead }.sorted() ==
                o.courses.mapNotNull { it.course.reminderLead }.sorted() &&
                events.map { Triple(it.title, it.dateEpochDay, it.startMinute) }.sortedBy { it.first } ==
                o.events.map { Triple(it.title, it.dateEpochDay, it.startMinute) }.sortedBy { it.first } &&
                exceptions.map { it.dateEpochDay to it.targetEpochDay } ==
                o.exceptions.map { it.dateEpochDay to it.targetEpochDay }
    }
}
