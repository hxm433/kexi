package com.kexi.timetable.ui.vm.usecase

import android.app.Application
import android.net.Uri
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.data.db.entity.ImportBatchEntity
import com.kexi.timetable.data.io.CappedStream
import com.kexi.timetable.data.io.ScheduleIo
import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.ui.vm.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 导入批次撤销 + 备份的导出与覆盖式恢复。 */
internal class DataTransferUseCase(
    private val repo: KexiRepository,
    private val uiScope: CoroutineScope,
    stateScope: CoroutineScope,
    private val app: Application,
    private val stateProvider: () -> AppState,
    private val onToast: (String?) -> Unit,
    private val syncSideEffects: () -> Unit
) {

    /** 导入历史：设置页按批次列出来，可以逐批撤销。 */
    val importBatches: StateFlow<List<ImportBatchEntity>> =
        repo.observeImportBatches().stateIn(
            stateScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    fun undoBatch(id: Long) {
        uiScope.launch {
            catchingCancellable { repo.undoBatch(id) }
                .onSuccess {
                    syncSideEffects()
                    onToast("✓ 已撤销这一批导入")
                }
                .onFailure { onToast("✗ 撤销失败：${it.message}") }
        }
    }

    fun undoLastImport() {
        uiScope.launch {
            catchingCancellable {
                val latest = repo.observeImportBatches().firstOrNull()?.firstOrNull()
                    ?: error("还没有导入记录")
                repo.undoBatch(latest.id)
            }.onSuccess {
                syncSideEffects()
                onToast("✓ 已撤销上次导入")
            }.onFailure { onToast("✗ 撤销失败：${it.message}") }
        }
    }

    fun restoreFrom(uri: Uri, onDone: (String) -> Unit) {
        uiScope.launch {
            catchingCancellable {
                val text = app.contentResolver.openInputStream(uri)?.use {
                    CappedStream
                        .readBytes(it, CappedStream.MAX_EXTERNAL_BYTES)
                        .toString(Charsets.UTF_8)
                } ?: error("无法读取所选文件")
                val payload = ScheduleIo.readBackup(text)
                if (payload.isEmpty) error("备份里没有任何学期或课程")
                repo.restoreBackup(payload)
            }.onSuccess {
                syncSideEffects()
                onDone(it.message())
            }.onFailure { onDone("✗ 恢复失败：${it.message}") }
        }
    }

    fun exportTo(uri: Uri, format: String, onDone: (String) -> Unit) {
        uiScope.launch {
            runCatching {
                val s = stateProvider()
                val semester = s.semester ?: error("还没有学期")
                val timetable = s.timetable ?: error("还没有课表")
                val scheme = s.scheme ?: error("还没有节次方案")

                val content = when (format) {
                    "ics" -> ScheduleIo.writeIcs(semester, s.courses, scheme)
                    "csv" -> ScheduleIo.writeCsv(s.courses)
                    else -> ScheduleIo.writeBackup(
                        semesters = listOf(semester),
                        timetables = s.timetables,
                        schemes = listOf(scheme),
                        coursesByTable = mapOf(timetable.id to s.courses),
                        exceptions = s.exceptions,
                        eventsByTable = mapOf(timetable.id to s.events)
                    )
                }
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: error("无法写入文件")
                "✓ 已导出 ${content.length} 字节"
            }.onSuccess(onDone).onFailure { onDone("✗ 导出失败：${it.message}") }
        }
    }
}