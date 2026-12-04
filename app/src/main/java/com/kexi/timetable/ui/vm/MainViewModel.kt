package com.kexi.timetable.ui.vm

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kexi.timetable.KexiApp
import com.kexi.timetable.core.log.DiagLog
import com.kexi.timetable.data.ScheduleSync
import com.kexi.timetable.data.db.entity.ImportBatchEntity
import com.kexi.timetable.data.prefs.Settings
import com.kexi.timetable.domain.model.CalendarEvent
import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.model.Timetable
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.ui.vm.usecase.AppearanceSettingsUseCase
import com.kexi.timetable.ui.vm.usecase.CalendarUseCase
import com.kexi.timetable.ui.vm.usecase.DataTransferUseCase
import com.kexi.timetable.ui.vm.usecase.ScheduleDayUseCase
import com.kexi.timetable.ui.vm.usecase.SemesterUseCase
import com.kexi.timetable.ui.vm.usecase.TimetableEditor
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine

import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class AppState(
    val settings: Settings = Settings(),
    val semester: Semester? = null,
    /** 所有学期：设置页用来切换 */
    val semesters: List<Semester> = emptyList(),
    val timetables: List<Timetable> = emptyList(),
    val timetable: Timetable? = null,
    val scheme: SectionScheme? = null,
    val courses: List<CourseWithSlots> = emptyList(),
    val exceptions: List<DayException> = emptyList(),
    val events: List<CalendarEvent> = emptyList()
) {
    fun weekOf(date: LocalDate): Int =
        semester?.let { WeekMath.weekOf(date, it.startEpochDay) } ?: 0

    fun currentWeek(): Int = weekOf(LocalDate.now()).coerceAtLeast(1)

    /** 当前方案一共有几节（含午休这类自定义时段），拖动越界的上界。 */
    /** 最后一节的编号：用 max idx 而不是 size，插过午休时段时更准。 */
    fun sectionCount(): Int = scheme?.effectiveSlots()?.maxOfOrNull { it.idx } ?: 15
}

private const val TAG = "MainViewModel"

/**
 * 应用状态的唯一持有者 + UI 入口。
 *
 * 具体业务按职责拆到 `ui.vm.usecase` 下的六个用例类：
 * `TimetableEditor`（课程与拖动）、`ScheduleDayUseCase`（例外日）、
 * `SemesterUseCase`（学期/课表/节次方案）、`AppearanceSettingsUseCase`（外观与提醒设置）、
 * `CalendarUseCase`（日程）、`DataTransferUseCase`（导入撤销与备份导出/恢复）。
 * 这里的每个 public 方法都只是原签名的一行委托 —— UI 侧的调用点无需改动。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = (app as KexiApp).container.repo
    private val store = (app as KexiApp).container.settingsStore

    /**
     * 带异常兜底的 UI 协程作用域，替代 `uiScope.launch`。
     *
     * `viewModelScope` 的未捕获异常会交给 `Thread.uncaughtExceptionHandler` ——
     * 在 Android 上就是**整个应用闪退**。而本类有 50 多处 `launch`，几乎全是
     * Room / DataStore 写操作（磁盘满、DB 损坏、约束冲突都可能抛）。
     * 与其在 50 处各包一层 `runCatching`（既啰嗦又容易漏），不如在 scope 上装一个
     * 统一的 `CoroutineExceptionHandler`：记日志、不崩。
     *
     * 语义与 `viewModelScope` 保持一致：
     *  - `SupervisorJob`：一个子协程失败不影响其他（同 viewModelScope）
     *  - `Dispatchers.Main.immediate`：同 viewModelScope
     *  - `onCleared()` 里手动 cancel —— 这是**必须**的，否则 ViewModel 销毁后协程仍活着。
     */
    private val uiScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> DiagLog.error(TAG, "UI 协程异常（已拦下，未崩溃）", e) }
    )

    override fun onCleared() {
        super.onCleared()
        uiScope.cancel()
    }

    private val schemeFlow = MutableStateFlow<SectionScheme?>(null)

    /**
     * 设置流：**只订阅一次，其余位置复用同一个上游**。
     *
     * 原来是三条独立的 `repo.settings` 订阅（semesterFlow / timetableFlow / coreFlow 各一次），
     * 加上 `repo.observeSemesters()` 两次 —— DataStore 每写一次，这些上游各跑一遍映射、
     * 各造一个 `Settings` 对象，再驱动三轮 `combine` 重算。
     *
     * 现状并不卡（`state` 是 StateFlow，值相等时下游不重组），但同一次数据变化被算三遍
     * 是确定的浪费，且三份副本将来若被分别改造容易走偏。
     *
     * `WhileSubscribed(5_000)` 与下方 `state` 用同一套启停策略：有 UI 订阅才跑，
     * 退到后台 5 秒后停。这样「ViewModel 存活但界面不在」时不会比改造前多订阅 DataStore。
     * 初值 `Settings()` 与 `AppState()` 的默认值一致，首帧表现与改造前完全相同。
     */
    private val settingsFlow = repo.settings.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings()
    )

    /** 学期列表也只订阅一次（原来 semesterFlow 与 coreFlow 各订阅一次）。 */
    private val semestersFlow = repo.observeSemesters().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList()
    )

    private val semesterFlow = combine(semestersFlow, settingsFlow) { list, s ->
        list.firstOrNull { it.id == s.currentSemesterId } ?: list.firstOrNull()
    }

    private val timetablesFlow = semesterFlow.flatMapLatest { sem ->
        if (sem == null) flowOf(emptyList()) else repo.observeTimetables(sem.id)
    }

    private val timetableFlow = combine(timetablesFlow, settingsFlow) { list, s ->
        list.firstOrNull { it.id == s.currentTimetableId } ?: list.firstOrNull()
    }

    private val coursesFlow = timetableFlow.flatMapLatest { t ->
        if (t == null) flowOf(emptyList()) else repo.observeCourses(t.id)
    }

    private val exceptionsFlow = timetableFlow.flatMapLatest { t ->
        if (t == null) flowOf(emptyList()) else repo.observeExceptions(t.id)
    }

    private val eventsFlow: Flow<List<CalendarEvent>> = timetableFlow.flatMapLatest { t ->
        if (t == null) flowOf(emptyList<CalendarEvent>()) else repo.observeEvents(t.id)
    }

    private data class Core(
        val settings: Settings,
        val semester: Semester?,
        val semesters: List<Semester>,
        val timetables: List<Timetable>,
        val timetable: Timetable?
    )

    private val coreFlow = combine(
        settingsFlow, semesterFlow, semestersFlow, timetablesFlow, timetableFlow
    ) { s, sem, all, ts, t -> Core(s, sem, all, ts, t) }

    val state: StateFlow<AppState> = combine(
        coreFlow, coursesFlow, exceptionsFlow, schemeFlow, eventsFlow
    ) { c, courses, exceptions, scheme, events ->
        AppState(
            settings = c.settings,
            semester = c.semester,
            semesters = c.semesters,
            timetables = c.timetables,
            timetable = c.timetable,
            scheme = scheme,
            courses = courses,
            exceptions = exceptions,
            events = events
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppState())

    private val _selectedWeek = MutableStateFlow<Int?>(null)
    val selectedWeek: StateFlow<Int?> = _selectedWeek.asStateFlow()

    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val editor = TimetableEditor(
        repo = repo,
        uiScope = uiScope,
        stateProvider = { state.value },
        onToast = { _toast.value = it },
        syncSideEffects = { syncSideEffects() }
    )

    private val scheduleDay = ScheduleDayUseCase(
        repo = repo,
        uiScope = uiScope,
        stateProvider = { state.value },
        onToast = { _toast.value = it },
        syncSideEffects = { syncSideEffects() }
    )

    private val semester = SemesterUseCase(
        repo = repo,
        uiScope = uiScope,
        store = store,
        stateProvider = { state.value },
        onToast = { _toast.value = it },
        syncSideEffects = { syncSideEffects() },
        onSchemeChanged = { schemeFlow.value = it }
    )

    private val appearance = AppearanceSettingsUseCase(
        uiScope = uiScope,
        store = store,
        stateProvider = { state.value },
        syncSideEffects = { syncSideEffects() },
        saveScheme = { semester.saveScheme(it) },
        app = app
    )

    private val calendar = CalendarUseCase(
        repo = repo,
        uiScope = uiScope,
        stateProvider = { state.value },
        onToast = { _toast.value = it }
    )

    private val dataTransfer = DataTransferUseCase(
        repo = repo,
        uiScope = uiScope,
        stateScope = viewModelScope,
        app = app,
        stateProvider = { state.value },
        onToast = { _toast.value = it },
        syncSideEffects = { syncSideEffects() }
    )

    init {
        uiScope.launch {
            timetableFlow.collect { t -> schemeFlow.value = repo.schemeFor(t) }
        }
        // 记录「数据形态」而不记录每次变化。
        //
        // 为什么需要这一步：用户报「课表不显示」「换了学期就空了」时，
        // 代码里往往**没有任何异常**，只是数据本来就是空的 —— 这种问题
        // 靠 Error 日志查不到，只能靠「当时有几门课、几节课、学期是哪个」。
        //
        // 只在两种情况记：
        // 1. 首次数据就绪（给一份基线快照）
        // 2. 关键规模变化（课程数或学期变了）
        // 不记录每次渲染、每次滚动，保持日志稀疏。
        uiScope.launch {
            var lastSig: String? = null
            state.collect { s ->
                val sig = buildString {
                    append(s.semesters.size).append('/')
                    append(s.semester?.id ?: -1).append('/')
                    append(s.timetable?.id ?: -1).append('/')
                    append(s.courses.size).append('/')
                    append(s.scheme?.effectiveSlots()?.size ?: -1)
                }
                if (sig == lastSig) return@collect
                lastSig = sig
                DiagLog.info(
                    TAG,
                    "数据形态 学期=${s.semesters.size} 当前学期=${s.semester?.name ?: "无"} " +
                        "课表=${s.timetable?.name ?: "无"} 课程=${s.courses.size} " +
                        "节次=${s.scheme?.effectiveSlots()?.size ?: 0}",
                    detail = if (s.courses.isEmpty() && s.semester != null) {
                        "课表为空：若用户看到「没课」，先查这个"
                    } else null
                )
            }
        }
    }

    fun selectTab(i: Int) {
        if (_tab.value != i) {
            // 仅在「详细」档记录。页面切换是复现类问题最需要的上下文
            // （「点了什么之后就不对了」），但它本身太高频，标准档记不起。
            DiagLog.verbose(TAG, "切换页面 ${_tab.value} → $i")
        }
        _tab.value = i
    }

    fun selectWeek(w: Int?) {
        if (_selectedWeek.value != w) {
            DiagLog.verbose(TAG, "切换周次 ${_selectedWeek.value ?: "本周"} → ${w ?: "本周"}")
        }
        _selectedWeek.value = w
    }

    fun toast(msg: String) { _toast.value = msg }

    fun consumeToast() { _toast.value = null }

    /** 课表变了：重排提醒（内部做了合并）。 */
    private fun syncSideEffects() = ScheduleSync.onScheduleChanged(getApplication())

    // ---------- 课程 ----------

    fun saveCourse(
        editingId: Long,
        name: String,
        teacher: String,
        room: String,
        note: String,
        category: Int,
        colorArgb: Int,
        credit: Float,
        slots: List<CourseSlot>,
        onDone: (Boolean, String) -> Unit
    ) = editor.saveCourse(
        editingId, name, teacher, room, note, category, colorArgb, credit, slots, onDone
    )

    fun shiftCourseToFree(courseId: Long) = editor.shiftCourseToFree(courseId)

    fun deleteCourse(id: Long) = editor.deleteCourse(id)

    fun toggleStar(course: Course) = editor.toggleStar(course)

    fun moveBlock(courseId: Long, day: Int, start: Int, end: Int, dayDelta: Int, secDelta: Int) =
        editor.moveBlock(courseId, day, start, end, dayDelta, secDelta)

    fun resizeBlock(courseId: Long, day: Int, start: Int, end: Int, newEnd: Int) =
        editor.resizeBlock(courseId, day, start, end, newEnd)

    // ---------- 例外日 ----------

    fun cancelToday(date: LocalDate, courseId: Long?, courseName: String?) =
        scheduleDay.cancelToday(date, courseId, courseName)

    fun clearExceptions(date: LocalDate) = scheduleDay.clearExceptions(date)

    // ---------- 学期 / 课表 ----------

    fun createSemester(name: String, weeks: Int) = semester.createSemester(name, weeks)

    fun switchTimetable(id: Long) = semester.switchTimetable(id)

    fun switchSemester(id: Long) = semester.switchSemester(id)

    fun createTimetable(name: String) = semester.createTimetable(name)

    // ---------- 节次方案 ----------

    fun saveScheme(scheme: SectionScheme) = semester.saveScheme(scheme)

    // ---------- 学期校准 ----------

    fun shiftSemesterStart(days: Long) = semester.shiftSemesterStart(days)

    fun setTotalWeeks(n: Int) = semester.setTotalWeeks(n)

    fun alignSemesterToThisWeek() = semester.alignSemesterToThisWeek()

    // ---------- 设置 ----------

    fun setGlassEnabled(v: Boolean) = appearance.setGlassEnabled(v)
    fun setBlur(v: Int) = appearance.setBlur(v)
    fun setRefraction(v: Int) = appearance.setRefraction(v)
    fun setAberration(v: Boolean) = appearance.setAberration(v)
    fun setDepth(v: Boolean) = appearance.setDepth(v)
    fun setReadability(v: Int) = appearance.setReadability(v)
    fun setContrast(v: Int) = appearance.setContrast(v)
    fun setSaturation(v: Int) = appearance.setSaturation(v)
    fun setThemeMode(v: Int) = appearance.setThemeMode(v)
    fun setDynamicColor(v: Boolean) = appearance.setDynamicColor(v)
    fun setWallpaper(id: Int) = appearance.setWallpaper(id)

    /** 自定义背景的清晰度：0 清晰 / 1 轻微 / 2 柔和 */
    fun setWallpaperSharpness(v: Int) = appearance.setWallpaperSharpness(v)

    /** 选相册图片当壁纸：存 URI 的同时把壁纸切到「相册」。 */
    fun setWallpaperUri(uri: String?) = appearance.setWallpaperUri(uri)

    fun setShowTeacher(v: Boolean) = appearance.setShowTeacher(v)

    /** 改日志详细程度（落设置的同时同步 DiagLog 的缓冲容量）。 */
    fun setDiagVerbosity(v: Int) = appearance.setDiagVerbosity(v)

    fun setShowRoom(v: Boolean) = appearance.setShowRoom(v)
    fun setShowWeeks(v: Boolean) = appearance.setShowWeeks(v)
    fun setShowOtherWeek(v: Boolean) = appearance.setShowOtherWeek(v)
    fun setCellHeight(v: Int) = appearance.setCellHeight(v)
    fun setMorningCount(v: Int) = appearance.setMorningCount(v)
    fun setAfternoonCount(v: Int) = appearance.setAfternoonCount(v)

    /** 面板与课程块共用同一个圆角（dp），范围校验在 SettingsStore 内。 */
    fun setCornerRadius(v: Int) = appearance.setCornerRadius(v)

    fun setReminderEnabled(v: Boolean) = appearance.setReminderEnabled(v)

    fun setReminderLead(v: Int) = appearance.setReminderLead(v)

    fun setEndReminder(v: Boolean) = appearance.setEndReminder(v)

    /** 免打扰时段；start == end 表示关闭。 */
    fun setQuietHours(start: Int, end: Int) = appearance.setQuietHours(start, end)

    /** 恢复「三段各自起排」的默认时间表（保留上午/下午/晚上节数）。 */
    fun restoreGroupedScheme() = appearance.restoreGroupedScheme()

    /** 改某一时段的起始时刻（0=上午 1=下午 2=晚上），并立即按新起点重建方案。 */
    fun setGroupStart(group: Int, minute: Int) = appearance.setGroupStart(group, minute)

    fun setAnime(v: Boolean) = appearance.setAnime(v)

    fun setHaptics(v: Boolean) = appearance.setHaptics(v)

    /** 常驻后台开关：把服务真实启停结果回给界面。 */
    fun setKeepAlive(v: Boolean, onResult: (Boolean) -> Unit = {}) =
        appearance.setKeepAlive(v, onResult)

    // ---------- 日程 ----------

    fun addEvent(title: String, date: LocalDate, startMinute: Int, endMinute: Int, note: String) =
        calendar.addEvent(title, date, startMinute, endMinute, note)

    fun deleteEvent(id: Long) = calendar.deleteEvent(id)

    // ---------- 导出 / 撤销 ----------

    /** 导入历史：设置页按批次列出来，可以逐批撤销。 */
    val importBatches: StateFlow<List<ImportBatchEntity>> = dataTransfer.importBatches

    fun undoBatch(id: Long) = dataTransfer.undoBatch(id)

    /** 撤销最近一次导入：设置页随时能把上一批清掉。 */
    fun undoLastImport() = dataTransfer.undoLastImport()

    /** 从 JSON 备份**覆盖式**恢复。 */
    fun restoreFrom(uri: Uri, onDone: (String) -> Unit) = dataTransfer.restoreFrom(uri, onDone)

    fun exportTo(uri: Uri, format: String, onDone: (String) -> Unit) =
        dataTransfer.exportTo(uri, format, onDone)
}