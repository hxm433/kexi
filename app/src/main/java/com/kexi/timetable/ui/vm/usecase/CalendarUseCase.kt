package com.kexi.timetable.ui.vm.usecase

import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.domain.model.CalendarEvent
import com.kexi.timetable.ui.vm.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 日程增删。 */
internal class CalendarUseCase(
    private val repo: KexiRepository,
    private val uiScope: CoroutineScope,
    private val stateProvider: () -> AppState,
    private val onToast: (String?) -> Unit
) {

    fun addEvent(title: String, date: LocalDate, startMinute: Int, endMinute: Int, note: String) {
        val tid = stateProvider().timetable?.id ?: return
        if (title.isBlank()) { onToast("✗ 日程标题不能为空"); return }
        uiScope.launch {
            repo.addEvent(
                CalendarEvent(
                    timetableId = tid, title = title.trim(), note = note,
                    dateEpochDay = date.toEpochDay(), startMinute = startMinute, endMinute = endMinute
                )
            )
            onToast("✓ 已添加日程")
        }
    }

    fun deleteEvent(id: Long) {
        uiScope.launch { repo.deleteEvent(id); onToast("✓ 已删除日程") }
    }
}