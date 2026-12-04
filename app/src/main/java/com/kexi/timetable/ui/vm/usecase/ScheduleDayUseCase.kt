package com.kexi.timetable.ui.vm.usecase

import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.ui.vm.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 例外日（今天停课 / 恢复当天课表）。 */
internal class ScheduleDayUseCase(
    private val repo: KexiRepository,
    private val uiScope: CoroutineScope,
    private val stateProvider: () -> AppState,
    private val onToast: (String?) -> Unit,
    private val syncSideEffects: () -> Unit
) {

    fun cancelToday(date: LocalDate, courseId: Long?, courseName: String?) {
        val tid = stateProvider().timetable?.id ?: return
        uiScope.launch {
            repo.addException(
                DayException(
                    timetableId = tid,
                    dateEpochDay = date.toEpochDay(),
                    kind = if (courseId == null) DayException.KIND_CANCEL_DAY else DayException.KIND_CANCEL_COURSE,
                    courseId = courseId
                )
            )
            syncSideEffects()
            onToast(if (courseName == null) "✓ 今天停课" else "✓ 已停「$courseName」")
        }
    }

    fun clearExceptions(date: LocalDate) {
        val tid = stateProvider().timetable?.id ?: return
        uiScope.launch {
            repo.exceptionsOf(tid).filter { it.dateEpochDay == date.toEpochDay() }
                .forEach { repo.removeException(it.id) }
            syncSideEffects()
            onToast("✓ 已恢复当天课表")
        }
    }
}