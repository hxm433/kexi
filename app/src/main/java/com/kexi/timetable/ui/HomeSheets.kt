package com.kexi.timetable.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.ui.glass.BackdropLayer
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.GlassZ
import com.kexi.timetable.ui.vm.AppState
import com.kexi.timetable.ui.vm.MainViewModel

/**
 * 设置全屏页的浮层宿主：只做层级提升，状态仍在 [KexiRoot]。
 */
@Composable
internal fun SettingsOverlay(
    state: AppState,
    vm: MainViewModel,
    glass: GlassStyle,
    openTimeDisplay: Boolean,
    onTimeDisplayOpened: () -> Unit,
    onBack: () -> Unit,
    onEditCourse: (CourseWithSlots) -> Unit
) {
    Box(Modifier.zIndex(GlassZ.OVERLAY)) {
        SettingsScreen(
            state = state,
            vm = vm,
            glass = glass,
            openTimeDisplay = openTimeDisplay,
            onTimeDisplayOpened = onTimeDisplayOpened,
            onBack = onBack,
            onEditCourse = onEditCourse
        )
    }
}

/**
 * 课程编辑面板的浮层宿主。
 */
@Composable
internal fun CourseEditorOverlay(
    state: AppState,
    editing: CourseWithSlots?,
    presetDay: Int?,
    presetSection: Int?,
    glass: GlassStyle,
    errorText: String?,
    onDismiss: () -> Unit,
    onSave: (Long, String, String, String, String, Int, Int, Float, List<CourseSlot>) -> Unit
) {
    Box(Modifier.zIndex(GlassZ.OVERLAY)) {
        CourseEditorSheet(
            state = state,
            editing = editing,
            presetDay = presetDay,
            presetSection = presetSection,
            glass = glass,
            errorText = errorText,
            onDismiss = onDismiss,
            onSave = onSave
        )
    }
}

/**
 * 课程详情浮层宿主。
 */
@Composable
internal fun CourseDetailOverlay(
    item: CourseWithSlots,
    week: Int,
    day: Int,
    glass: GlassStyle,
    contentBackdrop: BackdropLayer?,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onToggleStar: () -> Unit,
    onCancelToday: () -> Unit,
    onFindFreeSlot: () -> Unit,
    onDelete: () -> Unit
) {
    Box(Modifier.zIndex(GlassZ.OVERLAY)) {
        CourseDetailSheet(
            item = item,
            week = week,
            day = day,
            glass = glass,
            onDismiss = onDismiss,
            onEdit = onEdit,
            onToggleStar = onToggleStar,
            onCancelToday = onCancelToday,
            onFindFreeSlot = onFindFreeSlot,
            onDelete = onDelete,
            contentBackdrop = contentBackdrop
        )
    }
}