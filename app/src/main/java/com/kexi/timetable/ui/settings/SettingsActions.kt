package com.kexi.timetable.ui.settings

import android.net.Uri
import com.kexi.timetable.data.db.entity.ImportBatchEntity
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.ui.vm.MainViewModel
import kotlinx.coroutines.flow.StateFlow

internal interface DataActions {
    fun toast(msg: String)
    fun undoBatch(id: Long)
    fun setDiagVerbosity(v: Int)
    val importBatches: StateFlow<List<ImportBatchEntity>>
    fun deleteCourse(id: Long)
    fun restoreFrom(uri: Uri, onDone: (String) -> Unit)
    fun exportTo(uri: Uri, format: String, onDone: (String) -> Unit)
}

internal interface AppearanceActions {
    fun setThemeMode(v: Int)
    fun setDynamicColor(v: Boolean)
    fun setGlassEnabled(v: Boolean)
    fun setBlur(v: Int)
    fun setRefraction(v: Int)
    fun setAberration(v: Boolean)
    fun setDepth(v: Boolean)
    fun setReadability(v: Int)
    fun setContrast(v: Int)
    fun setSaturation(v: Int)
    fun setWallpaper(id: Int)
    fun setWallpaperUri(uri: String?)
    fun setWallpaperSharpness(v: Int)
    fun setAnime(v: Boolean)
    fun setHaptics(v: Boolean)
    fun setShowTeacher(v: Boolean)
    fun setShowRoom(v: Boolean)
    fun setShowWeeks(v: Boolean)
    fun setShowOtherWeek(v: Boolean)
    fun setCellHeight(v: Int)
    fun setCornerRadius(v: Int)
}

internal interface SemesterActions {
    fun createSemester(name: String, weeks: Int)
    fun switchTimetable(id: Long)
    fun switchSemester(id: Long)
    fun createTimetable(name: String)
    fun shiftSemesterStart(days: Long)
    fun setTotalWeeks(n: Int)
    fun alignSemesterToThisWeek()
}

internal interface ReminderActions {
    // 常驻开关失败时的提示仍由 ViewModel 的 toast 通道发出
    fun toast(msg: String)
    fun setReminderEnabled(v: Boolean)
    fun setReminderLead(v: Int)
    fun setEndReminder(v: Boolean)
    fun setQuietHours(start: Int, end: Int)
    fun setKeepAlive(v: Boolean, onResult: (Boolean) -> Unit = {})
}

internal interface TimeActions {
    fun saveScheme(scheme: SectionScheme)
    fun setMorningCount(v: Int)
    fun setAfternoonCount(v: Int)
    fun restoreGroupedScheme()
    fun setGroupStart(group: Int, minute: Int)

    // 「时间与显示」页的显示项
    fun setCellHeight(v: Int)
    fun setCornerRadius(v: Int)
    fun setShowTeacher(v: Boolean)
    fun setShowRoom(v: Boolean)
    fun setShowWeeks(v: Boolean)
    fun setShowOtherWeek(v: Boolean)
}

internal class VmSettingsActions(private val vm: MainViewModel) : DataActions, AppearanceActions,
    SemesterActions, ReminderActions, TimeActions {

    override fun toast(msg: String) { vm.toast(msg) }
    override fun undoBatch(id: Long) { vm.undoBatch(id) }
    override fun setDiagVerbosity(v: Int) { vm.setDiagVerbosity(v) }
    override val importBatches: StateFlow<List<ImportBatchEntity>> get() = vm.importBatches
    override fun deleteCourse(id: Long) { vm.deleteCourse(id) }
    override fun restoreFrom(uri: Uri, onDone: (String) -> Unit) = vm.restoreFrom(uri, onDone)
    override fun exportTo(uri: Uri, format: String, onDone: (String) -> Unit) =
        vm.exportTo(uri, format, onDone)

    override fun setThemeMode(v: Int) { vm.setThemeMode(v) }
    override fun setDynamicColor(v: Boolean) { vm.setDynamicColor(v) }
    override fun setGlassEnabled(v: Boolean) { vm.setGlassEnabled(v) }
    override fun setBlur(v: Int) { vm.setBlur(v) }
    override fun setRefraction(v: Int) { vm.setRefraction(v) }
    override fun setAberration(v: Boolean) { vm.setAberration(v) }
    override fun setDepth(v: Boolean) { vm.setDepth(v) }
    override fun setReadability(v: Int) { vm.setReadability(v) }
    override fun setContrast(v: Int) { vm.setContrast(v) }
    override fun setSaturation(v: Int) { vm.setSaturation(v) }
    override fun setWallpaper(id: Int) { vm.setWallpaper(id) }
    override fun setWallpaperUri(uri: String?) { vm.setWallpaperUri(uri) }
    override fun setWallpaperSharpness(v: Int) { vm.setWallpaperSharpness(v) }
    override fun setAnime(v: Boolean) { vm.setAnime(v) }
    override fun setHaptics(v: Boolean) { vm.setHaptics(v) }
    override fun setShowTeacher(v: Boolean) { vm.setShowTeacher(v) }
    override fun setShowRoom(v: Boolean) { vm.setShowRoom(v) }
    override fun setShowWeeks(v: Boolean) { vm.setShowWeeks(v) }
    override fun setShowOtherWeek(v: Boolean) { vm.setShowOtherWeek(v) }
    override fun setCellHeight(v: Int) { vm.setCellHeight(v) }
    override fun setCornerRadius(v: Int) { vm.setCornerRadius(v) }

    override fun createSemester(name: String, weeks: Int) { vm.createSemester(name, weeks) }
    override fun switchTimetable(id: Long) { vm.switchTimetable(id) }
    override fun switchSemester(id: Long) { vm.switchSemester(id) }
    override fun createTimetable(name: String) { vm.createTimetable(name) }
    override fun shiftSemesterStart(days: Long) { vm.shiftSemesterStart(days) }
    override fun setTotalWeeks(n: Int) { vm.setTotalWeeks(n) }
    override fun alignSemesterToThisWeek() { vm.alignSemesterToThisWeek() }

    override fun setReminderEnabled(v: Boolean) { vm.setReminderEnabled(v) }
    override fun setReminderLead(v: Int) { vm.setReminderLead(v) }
    override fun setEndReminder(v: Boolean) { vm.setEndReminder(v) }
    override fun setQuietHours(start: Int, end: Int) { vm.setQuietHours(start, end) }
    override fun setKeepAlive(v: Boolean, onResult: (Boolean) -> Unit) { vm.setKeepAlive(v, onResult) }

    override fun saveScheme(scheme: SectionScheme) { vm.saveScheme(scheme) }
    override fun setMorningCount(v: Int) { vm.setMorningCount(v) }
    override fun setAfternoonCount(v: Int) { vm.setAfternoonCount(v) }
    override fun restoreGroupedScheme() { vm.restoreGroupedScheme() }
    override fun setGroupStart(group: Int, minute: Int) { vm.setGroupStart(group, minute) }
}