package com.kexi.timetable.importer

import com.kexi.timetable.core.log.DiagLog
import android.app.Application
import android.util.Log
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.data.io.CappedStream
import com.kexi.timetable.importer.stitch.DraftMerger
import com.kexi.timetable.KexiApp

/**
 * 导入的 UI 状态机。
 *
 * 和主 ViewModel 分开：导入有自己的一套阶段（解析中 / 校对中 / 完成），
 * 混进主状态会让「课表数据」和「一次性流程」互相污染。
 */
private const val TAG = "ImportViewModel"

class ImportViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = (app as KexiApp).container.repo
    private val importer = ImportRepository(app, repo)

    private val _state = MutableStateFlow(ImportUiState())
    val state: StateFlow<ImportUiState> = _state.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    // ---------------- 入口 ----------------

    /** 选文件（截图 / PDF / docx / HTML / CSV / ics 都走这里，按魔数分发）。 */
    fun parseUri(uri: Uri) = parseUris(listOf(uri))

    /**
     * 多选入口。
     *
     * 全是图片 → 先尝试图像层拼接（重叠区只识别一次），失败由仓库内部回落逐张合并；
     * 含非图片 → 逐个按魔数解析，再按「课名+星期+起始节次」结构化合并。
     */
    fun parseUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _state.value = ImportUiState(phase = ImportPhase.PARSING)
            catchingCancellable {
                val files = uris.map { it to readBytes(it) }

                if (files.all { isImageHead(it.second) }) {
                    importer.parseImagesBytes(files.map { it.second })
                } else {
                    val schedules = files.map { (uri, bytes) ->
                        importer.parseFileBytes(bytes, uri.lastPathSegment.orEmpty())
                    }
                    DraftMerger.merge(schedules)
                }
            }.onSuccess { enterReview(it) }
                .onFailure {
                    // 只弹 toast 的话，除用户截图外无从排查；留一条带堆栈的日志。
                    DiagLog.warn(
                        TAG,
                        "解析文件失败（${uris.size} 个文件，首个 uri 尾段=${uris.first().lastPathSegment}）",
                        it
                    )
                    fail(it)
                }
        }
    }

    /**
     * 读一个 uri 的全部字节。
     *
     * 上限按文件头分档：先读 8 字节判类型，再决定允许读到多大。
     * 统一用文本的 2MB 会把「带校徽截图的教务 xlsx」（实测 23MB）直接拦掉，
     * 而那种文件本来就没法「拆分后重试」。
     */
    private fun readBytes(uri: Uri): ByteArray {
        val ctx = getApplication<Application>()
        return ctx.contentResolver.openInputStream(uri)?.use { input ->
            val buf = java.io.BufferedInputStream(input)
            buf.mark(8)
            val head = ByteArray(8)
            val n = buf.read(head)
            buf.reset()
            val limit = ImportRepository.limitFor(if (n > 0) head.copyOf(n) else ByteArray(0))
            CappedStream.readBytes(buf, limit)
        } ?: error("无法读取所选文件")
    }

    /** 只看文件头判断是否图片（PNG / JPEG / WEBP / GIF / BMP）。 */
    private fun isImageHead(bytes: ByteArray): Boolean {
        fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        if (at(0) == 0xFF && at(1) == 0xD8) return true                                   // JPEG
        if (at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47) return true  // PNG
        if (at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46) return true                    // GIF
        if (at(0) == 0x42 && at(1) == 0x4D) return true                                     // BMP
        if (at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 &&
            at(8) == 0x57 && at(9) == 0x45 && at(10) == 0x42 && at(11) == 0x50
        ) return true                                                                       // WEBP
        return false
    }

    /** 粘贴文本 / 分享文本 / 本地 HTML 文件。 */
    fun parseText(text: String, source: String = ImportRepository.SOURCE_PASTE) {
        viewModelScope.launch {
            _state.value = ImportUiState(phase = ImportPhase.PARSING)
            catchingCancellable { importer.parseTextContent(text) }
                .onSuccess { enterReview(it.copy(source = source)) }
                .onFailure {
                    DiagLog.warn(TAG, "解析文本失败（source=$source, 长度=${text.length}）", it)
                    fail(it)
                }
        }
    }

    private suspend fun enterReview(schedule: ParsedSchedule) {
        // 记一条「解析完成后的形态」：导入类问题用户最难描述清楚
        // （「我导了个课表，它说不行」），而这一条能立刻区分
        // 「解析没出东西」/「解析出了但全被冲突拦下」/「解析正常」。
        DiagLog.info(
            TAG,
            "解析完成 source=${schedule.source} 草案=${schedule.drafts.size} 警告=${schedule.warnings.size}",
            detail = schedule.warnings.take(3).joinToString("；") { it.toString() }.ifBlank { null }
        )
        if (schedule.isEmpty) {
            _state.value = ImportUiState(
                phase = ImportPhase.IDLE,
                error = schedule.warnings.firstOrNull()?.toString() ?: "没有解析出课程"
            )
            DiagLog.warn(TAG, "解析结果为空，未进校对页")
            return
        }
        // 进校对页前先算冲突：让用户一眼看到「哪几条会撞」，
        // 而不是点了确认才被整批拦下。算不出来（还没学期/课表）就按无冲突处理。
        val conflicts = catchingCancellable { conflictsFor(schedule) }.getOrDefault(emptyList())
        if (conflicts.isNotEmpty()) {
            DiagLog.info(TAG, "校对页算出 ${conflicts.size} 条冲突")
        }
        _state.value = ImportUiState(
            phase = ImportPhase.REVIEW,
            schedule = schedule,
            sourceLabel = sourceLabelOf(schedule.source),
            conflicts = conflicts
        )
    }

    private suspend fun conflictsFor(schedule: ParsedSchedule): List<ImportConflict> {
        val semester = repo.currentSemester() ?: return emptyList()
        val timetable = repo.currentTimetable(semester.id) ?: return emptyList()
        return findImportConflicts(repo.coursesOf(timetable.id), schedule.drafts)
    }

    private fun fail(e: Throwable) {
        // release 包里用户只看到一闪而过的 toast，事后完全无从排查。
        // 这里同步打一条 logcat：诊断日志（DiagLog）是给用户导出用的，
        // 而 logcat 是给我们定位问题用的，两条路都要留。
        android.util.Log.w("KEXI_IMPORT", "导入失败：${e.javaClass.simpleName}: ${e.message}", e)
        _state.value = ImportUiState(phase = ImportPhase.IDLE, error = e.message ?: "解析失败")
    }

    // ---------------- 校对 ----------------

    fun toggle(index: Int) {
        val s = _state.value.schedule ?: return
        _state.value = _state.value.copy(schedule = s.toggle(index))
    }

    fun selectAll(value: Boolean) {
        val s = _state.value.schedule ?: return
        _state.value = _state.value.copy(schedule = s.selectAll(value))
    }

    fun toggleDoubtsOnly() {
        _state.value = _state.value.copy(doubtsOnly = !_state.value.doubtsOnly)
    }

    /** 一键取消勾选所有冲突时段（保留不冲突的）。 */
    fun skipConflicts() {
        val state = _state.value
        val schedule = state.schedule ?: return
        val indices = state.conflictIndices
        if (indices.isEmpty()) return
        _state.value = state.copy(
            schedule = schedule.deselect(indices),
            error = null
        )
        _toast.tryEmit("已取消勾选 ${indices.size} 个冲突时段")
    }

    fun cancel() {
        _state.value = ImportUiState()
    }

    fun clearError() {
        if (_state.value.error != null) _state.value = _state.value.copy(error = null)
    }

    // ---------------- 落库 ----------------

    fun confirm() {
        val s = _state.value.schedule ?: return
        val picked = s.drafts.indices.filter { s.drafts[it].selected }.toSet()
        if (picked.isEmpty()) {
            _state.value = _state.value.copy(error = "还没有勾选任何课程")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(phase = ImportPhase.PARSING)
            catchingCancellable { importer.confirm(s, picked) }
                .onSuccess { result ->
                    _state.value = ImportUiState(
                        phase = ImportPhase.DONE,
                        message = result.message() + "。如需撤销，可到「设置 → 数据 → 导入历史」。",
                        lastBatchId = result.batchId
                    )
                    _toast.emit(result.message())
                }
                .onFailure { e ->
                    DiagLog.error(TAG, "导入落库失败（已勾选 ${picked.size} 条）", e)
                    _state.value = _state.value.copy(
                        phase = ImportPhase.REVIEW,
                        error = "导入失败：${e.message}"
                    )
                }
        }
    }

    /** 撤销上一次导入（DONE 阶段给一个快捷入口）。 */
    fun undoLast() {
        val id = _state.value.lastBatchId
        if (id == 0L) return
        viewModelScope.launch {
            catchingCancellable { importer.undo(id) }
                .onSuccess {
                    _state.value = ImportUiState()
                    _toast.emit("已撤销本次导入")
                }
                .onFailure {
                    DiagLog.error(TAG, "撤销导入批次失败（batchId=$id）", it)
                    _toast.emit("撤销失败：${it.message}")
                }
        }
    }

    fun dismissDone() {
        _state.value = ImportUiState()
    }

}
