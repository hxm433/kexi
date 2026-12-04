package com.kexi.timetable.ui.vm.usecase

import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.data.prefs.SettingsStore
import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.ui.vm.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** 学期 / 课表 / 节次方案的切换与校准。 */
internal class SemesterUseCase(
    private val repo: KexiRepository,
    private val uiScope: CoroutineScope,
    private val store: SettingsStore,
    private val stateProvider: () -> AppState,
    private val onToast: (String?) -> Unit,
    private val syncSideEffects: () -> Unit,
    private val onSchemeChanged: (SectionScheme?) -> Unit
) {

    fun createSemester(name: String, weeks: Int) {
        uiScope.launch {
            repo.createSemester(name.ifBlank { "新学期" }, LocalDate.now(), weeks)
            onToast("✓ 已创建学期")
        }
    }

    fun switchTimetable(id: Long) {
        uiScope.launch { store.setCurrentTimetable(id) }
    }

    fun switchSemester(id: Long) {
        uiScope.launch { store.setCurrentSemester(id) }
    }

    fun createTimetable(name: String) {
        val sem = stateProvider().semester ?: return
        uiScope.launch {
            repo.createTimetable(sem.id, name.ifBlank { "新课表" })
            onToast("✓ 已新建课表")
        }
    }

    // ---------- 节次方案 ----------

    fun saveScheme(scheme: SectionScheme) {
        uiScope.launch {
            catchingCancellable { repo.saveScheme(scheme) }
                .onSuccess {
                    onSchemeChanged(repo.schemeFor(stateProvider().timetable))
                    syncSideEffects()
                    onToast("✓ 节次已更新")
                }
                .onFailure { onToast("✗ 保存失败：${it.message}") }
        }
    }

    // ---------- 学期校准 ----------

    fun shiftSemesterStart(days: Long) {
        val sem = stateProvider().semester ?: return
        uiScope.launch {
            repo.updateSemester(sem.copy(startEpochDay = sem.startEpochDay + days))
            syncSideEffects()
            onToast(if (days > 0) "✓ 开学日后移 $days 天" else "✓ 开学日前移 ${-days} 天")
        }
    }

    fun setTotalWeeks(n: Int) {
        val sem = stateProvider().semester ?: return
        val weeks = n.coerceIn(8, 30)
        uiScope.launch {
            repo.updateSemester(sem.copy(totalWeeks = weeks))
            syncSideEffects()
            onToast("✓ 学期改为 $weeks 周")
        }
    }

    /** 把本学期第 1 周对齐到本周（开学日填错时的一键补救）。 */
    fun alignSemesterToThisWeek() {
        val sem = stateProvider().semester ?: return
        val monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        uiScope.launch {
            repo.updateSemester(sem.copy(startEpochDay = monday.toEpochDay()))
            syncSideEffects()
            onToast("✓ 已把本周设为第 1 周")
        }
    }
}