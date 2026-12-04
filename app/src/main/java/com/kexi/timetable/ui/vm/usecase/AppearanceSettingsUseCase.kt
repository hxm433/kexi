package com.kexi.timetable.ui.vm.usecase

import android.app.Application
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.core.log.Diag
import com.kexi.timetable.core.log.DiagLog
import com.kexi.timetable.data.prefs.SettingsStore
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.SectionSlot
import com.kexi.timetable.reminder.KeepAliveSync
import com.kexi.timetable.ui.vm.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 外观 / 显示 / 提醒 / 时间表相关的全部设置写入。
 *
 * 节次方案的重建通过注入的 [saveScheme] 落库，避免反向依赖另一个用例类。
 */
internal class AppearanceSettingsUseCase(
    private val uiScope: CoroutineScope,
    private val store: SettingsStore,
    private val stateProvider: () -> AppState,

    private val syncSideEffects: () -> Unit,
    private val saveScheme: (SectionScheme) -> Unit,
    private val app: Application
) {

    fun setGlassEnabled(v: Boolean): Job = uiScope.launch { store.setGlassEnabled(v) }
    fun setBlur(v: Int): Job = uiScope.launch { store.setBlurLevel(v) }
    fun setRefraction(v: Int): Job = uiScope.launch { store.setRefractionLevel(v) }
    fun setAberration(v: Boolean): Job = uiScope.launch { store.setAberration(v) }
    fun setDepth(v: Boolean): Job = uiScope.launch { store.setDepth(v) }
    fun setReadability(v: Int): Job = uiScope.launch { store.setReadabilityLevel(v) }
    fun setContrast(v: Int): Job = uiScope.launch { store.setContrastLevel(v) }
    fun setSaturation(v: Int): Job = uiScope.launch { store.setSaturationLevel(v) }
    fun setThemeMode(v: Int): Job = uiScope.launch { store.setThemeMode(v) }
    fun setDynamicColor(v: Boolean): Job = uiScope.launch { store.setDynamicColor(v) }
    fun setWallpaper(id: Int): Job = uiScope.launch { store.setWallpaper(id) }

    /** 自定义背景的清晰度：0 清晰 / 1 轻微 / 2 柔和 */
    fun setWallpaperSharpness(v: Int): Job = uiScope.launch { store.setWallpaperSharpness(v) }

    /** 选相册图片当壁纸：存 URI 的同时把壁纸切到「相册」。 */
    fun setWallpaperUri(uri: String?): Job = uiScope.launch {
        store.setWallpaperUri(uri)
        if (uri != null) store.setWallpaper(3)
    }
    fun setShowTeacher(v: Boolean): Job = uiScope.launch { store.setShowTeacher(v) }

    /**
     * 改日志详细程度。
     *
     * 除了落设置，**必须立刻同步到 DiagLog** —— 缓冲容量是 DiagLog 内部状态，
     * 不同步的话用户改了档位、界面数字变了、但实际容量没变。
     */
    fun setDiagVerbosity(v: Int): Job = uiScope.launch {
        store.setDiagVerbosity(v)
        Diag.setVerbosity(DiagLog.Verbosity.of(v))
    }
    fun setShowRoom(v: Boolean): Job = uiScope.launch { store.setShowRoom(v) }
    fun setShowWeeks(v: Boolean): Job = uiScope.launch { store.setShowWeeks(v) }
    fun setShowOtherWeek(v: Boolean): Job = uiScope.launch { store.setShowOtherWeek(v) }
    fun setCellHeight(v: Int): Job = uiScope.launch { store.setCellHeight(v) }
    fun setMorningCount(v: Int): Job = uiScope.launch { store.setMorningCount(v) }
    fun setAfternoonCount(v: Int): Job = uiScope.launch { store.setAfternoonCount(v) }
    /** 面板与课程块共用同一个圆角（dp）。 */
    // 范围校验已下沉到 SettingsStore.setCornerRadius（那里是数据的唯一入口）。
    // 这里不再重复 coerceIn —— 两处各写一份 8/32，将来改一处就会漂移。
    fun setCornerRadius(v: Int): Job = uiScope.launch { store.setCornerRadius(v) }

    fun setReminderEnabled(v: Boolean): Job = uiScope.launch {
        store.setReminderEnabled(v)
        syncSideEffects()
    }

    fun setReminderLead(v: Int): Job = uiScope.launch {
        store.setReminderLead(v)
        syncSideEffects()
    }

    fun setEndReminder(v: Boolean): Job = uiScope.launch {
        store.setEndReminder(v)
        syncSideEffects()
    }

    /** 免打扰时段；start == end 表示关闭。 */
    fun setQuietHours(start: Int, end: Int): Job = uiScope.launch {
        store.setQuiet(start, end)
        syncSideEffects()
    }

    /**
     * 恢复「三段各自起排」的默认时间表。
     *
     * 保留用户当前的上午 / 下午 / 晚上节数，只把时间重置为
     * 8:00 / 14:00 / 19:00 三组连排（组间留出午休与晚餐时段）。
     *
     * 为什么不直接 `uniform = true` + 清空 slots：那会退回「从 08:00 一路连排」，
     * 下午第一节落在 11:40，与用户的真实作息不符 —— 这正是本次要修的缺陷。
     */
    fun restoreGroupedScheme() {
        val s = stateProvider()
        val cur = s.scheme ?: return
        val morning = s.settings.morningCount
        val afternoon = s.settings.afternoonCount
        val total = cur.slotCount.coerceAtLeast(1)
        // 晚上部分取「总数 − 上午 − 下午」，保证总节数不变（用户的课程引用不会失效）
        val evening = (total - morning - afternoon).coerceAtLeast(0)
        val rebuilt = SectionScheme.grouped(
            morningCount = morning,
            afternoonCount = afternoon,
            eveningCount = evening,
            sectionMinutes = cur.sectionMinutes,
            breakMinutes = cur.breakMinutes,
            morningStart = s.settings.morningStartMinute,
            afternoonStart = s.settings.afternoonStartMinute,
            eveningStart = s.settings.eveningStartMinute
        ).copy(id = cur.id, name = cur.name)
        saveScheme(rebuilt)
    }

    /**
     * 改某一时段的起始时刻（0=上午 1=下午 2=晚上）。
     *
     * 两步必须一起做，顺序不能反：**先写设置，再按新设置重建方案**。
     * 反过来的话重建用的是旧起点，界面上「设置变了但课表没动」。
     *
     * 只平移该段，另外两段不受影响（见 [SectionScheme.withGroupStart]）。
     */
    fun setGroupStart(group: Int, minute: Int): Job = uiScope.launch {
        store.setGroupStartMinute(group, minute)
        val s = stateProvider()
        val cur = s.scheme ?: return@launch
        val m = s.settings.morningCount
        val a = s.settings.afternoonCount
        val firstIdx = when (group) {
            0 -> 1
            1 -> m + 1
            else -> m + a + 1
        }
        // 该组不存在（例如下午 0 节）时不做任何事，避免把别的段挪走
        if (cur.effectiveSlots().none { it.kind == SectionSlot.KIND_SECTION && it.idx == firstIdx }) {
            return@launch
        }
        saveScheme(cur.withGroupStart(group, firstIdx, minute))
    }

    fun setAnime(v: Boolean): Job = uiScope.launch { store.setAnime(v) }
    fun setHaptics(v: Boolean): Job = uiScope.launch { store.setHaptics(v) }

    /**
     * 常驻后台开关。
     *
     * 写入设置后立刻尝试启停服务，并把**真实结果**回给界面：
     * 服务可能因通知未开启或系统后台限制起不来，此时不能显示「已开启」，
     * 否则用户以为生效了，实际没有 —— 这类「静默失败」最难排查。
     *
     * @return true = 服务已按期望状态运行；false = 未能生效（界面应给提示）
     */
    fun setKeepAlive(v: Boolean, onResult: (Boolean) -> Unit = {}): Job = uiScope.launch {
        store.setKeepAlive(v)
        val ok = catchingCancellable {
            KeepAliveSync.apply(app, v)
        }.getOrDefault(false)
        // 关闭时 apply 返回 false 是「本来就该是停止状态」，不算失败
        onResult(if (v) ok else true)
    }

}