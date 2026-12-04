package com.kexi.timetable.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import android.net.Uri
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.schedule.OccurrenceBuilder
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.importer.ImportRepository
import com.kexi.timetable.importer.ImportViewModel
import com.kexi.timetable.importer.ShareInbox
import com.kexi.timetable.importer.ui.ImportReviewScreen
import com.kexi.timetable.importer.ui.ImportSheet
import com.kexi.timetable.ui.components.BottomDock
import com.kexi.timetable.ui.components.ImportingOverlay
import com.kexi.timetable.ui.components.ScheduleHeader
import com.kexi.timetable.ui.components.ToastHost
import com.kexi.timetable.ui.components.TodayHeader
import com.kexi.timetable.ui.glass.BackdropRegistry
import com.kexi.timetable.ui.glass.backdropSource
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassScaffold
import com.kexi.timetable.ui.glass.GlassZ
import com.kexi.timetable.ui.glass.rememberBackdropLayer
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.ui.glass.toGlassStyle
import com.kexi.timetable.ui.schedule.ScheduleScreen
import com.kexi.timetable.ui.theme.KexiTheme
import com.kexi.timetable.ui.vm.MainViewModel
import com.kexi.timetable.domain.time.WeekDayNames

/** 一次最多接受的截图数量：再多的话拼接图的内存和校对页的可用性都撑不住。 */
private const val MAX_IMPORT_IMAGES = 9

/**
 * 根容器：只负责「哪一页 + 哪些浮层」，不含任何一页的具体布局。
 *
 * 层级顺序对齐规范第六节：
 * 壁纸 → 顶栏/状态胶囊 → 主内容 → 底部停靠（药丸 + 导航）→ Sheet → Toast。
 */
@Composable
fun KexiRoot(vm: MainViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val tab by vm.tab.collectAsState()
    val selectedWeek by vm.selectedWeek.collectAsState()
    val toast by vm.toast.collectAsState()
    // 导入走独立 ViewModel：它有自己的阶段（解析中/校对中/完成），
    // 和课表数据分开，避免一次性流程污染主状态
    val importVm: ImportViewModel = viewModel()
    val importState by importVm.state.collectAsState()

    var editorOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CourseWithSlots?>(null) }
    // 保存被拒的原因（时间冲突）：留在编辑面板里，别只弹一下 toast
    var editorError by remember { mutableStateOf<String?>(null) }
    // 拖动底部导航时的联动进度（-1..1）：主内容跟着手指偏一点，松手归零
    var navDrag by remember { mutableFloatStateOf(0f) }

    // 点空白格进来时带的「星期 / 节次」，新建课程直接落到那一格
    var editorPreset by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // 详情只存 id + 点进来的那一天：数据一变就跟着变，不会停在旧快照上
    var detailId by remember { mutableStateOf<Long?>(null) }
    var detailDay by remember { mutableIntStateOf(1) }
    var settingsOpen by remember { mutableStateOf(false) }
    var wantTimeDisplay by remember { mutableStateOf(false) }

    var importSheetOpen by remember { mutableStateOf(false) }
    val ctx = LocalContext.current

    // 截图 / 文件都走同一个解析入口：按魔数自动分发格式，用户不用管扩展名。
    // 多选是为了「一张图截不下整周课表」的场景：一次框选多张，重叠部分只识别一次。
    val pickImport = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            // 选完立刻收起面板。
            //
            // 面板是 Dialog（独立窗口层），而「正在识别…」遮罩在主 composition 里，
            // 遮罩盖不住 Dialog —— 两者会同时显示，看起来像「识别转圈叠在面板上」。
            // 失败时由下面的 LaunchedEffect 重新打开面板并显示原因。
            importSheetOpen = false
            if (uris.size > MAX_IMPORT_IMAGES) {
                vm.toast("一次最多 $MAX_IMPORT_IMAGES 张，已取前 $MAX_IMPORT_IMAGES 张")
            }
            val picked = uris.take(MAX_IMPORT_IMAGES)
            if (picked.size == 1) picked.first().let { importVm.parseUri(it) }
            else importVm.parseUris(picked)
        }
    }
    // 导入结果统一转成 toast；撤销入口在设置页
    LaunchedEffect(Unit) {
        importVm.toast.collect { vm.toast(it) }
    }
    // 解析失败：**重新打开导入面板并把原因常驻在面板里**。
    //
    // 旧实现只弹一句 toast，一秒就消失。用户的原话是「截图识别完全无法使用」——
    // 因为点完只剩一个空首页，既不知道失败原因也不知道该重试什么。
    // 现在失败后面板弹回来，红条写着原因，重试按钮就在下面。
    //
    // 用 key 包一层：错误文本相同（比如连着两次「图片里没识别出文字」）时
    // LaunchedEffect 不会重放，第二次失败面板就不会弹回来。
    LaunchedEffect(importState.error, importState.phase) {
        if (importState.error != null && !importState.isBusy) {
            vm.toast("✗ ${importState.error}")
            importSheetOpen = true
        }
    }
    // 从别的 App 分享进来的内容。读 version 是为了 App 已在前台时也能接住 onNewIntent。
    val shareVersion = ShareInbox.version
    LaunchedEffect(shareVersion) {
        ShareInbox.consumeText()?.let {
            importVm.parseText(it, ImportRepository.SOURCE_SHARE_TEXT)
        }
        ShareInbox.consumeUri()?.let { importVm.parseUri(it) }
        ShareInbox.consumeRejection()?.let {
            vm.toast("✗ 分享未导入：$it")
        }
    }

    // 从通知点进来的跳转意图。
    //
    // 必须读 version 而不是只在 LaunchedEffect(Unit) 里取一次：
    // 通知点击发生时 App 常常已在前台（singleTask 不会重建 Activity），
    // 此时 onNewIntent → NavInbox 会自增 version，这个 effect 才会重放。
    //
    // ── 冷启动时序 ──
    // 从通知冷启动时，Activity.onCreate 里 handleNavigation 已经把意图放进 NavInbox，
    // 但第一帧组合时 Room 还没把 courses 查出来（state 仍是初始空值）。
    // 若此时就消费并做「课程是否存在」的校验，exists 必然为 false，
    // 一次合法的跳转会被静默丢弃 —— 表现就是「点了通知，App 开了但停在首页」。
    // 所以把「数据是否就绪」也作为 key：未就绪时**不消费**（意图留在 inbox），
    // 就绪后 effect 重放，再正常取件。
    val navVersion = NavInbox.version
    val dataReady = state.semester != null
    LaunchedEffect(navVersion, dataReady) {
        if (!dataReady) return@LaunchedEffect
        // 取课程详情（通知 / 「今日」用）。
        NavInbox.consumeCourse()?.let { (id, day) ->
            // 用 id 反查真实课程，确认它当前还存在 —— 通知可能是几小时前发的，
            // 期间用户已经把这门课删了。查不到就不跳，避免弹出一个空详情。
            val exists = state.courses.any { it.course.id == id }
            if (exists) {
                detailId = id
                detailDay = day
            }
        }
    }

    val today = rememberToday()

    KexiTheme(state.settings) {
        val glass = remember(state.settings) { state.settings.toGlassStyle() }
        val totalWeeks = state.semester?.totalWeeks ?: 20
        val currentWeek = state.currentWeek()
        val week = selectedWeek ?: currentWeek
        // 用 WeekDayNames.full() 而不是直接索引 DAY_CN：
        // 直接索引没有越界保护，容易在空列表上越界。
        val weekday = WeekDayNames.full(today.dayOfWeek.value)

        // 状态胶囊内容：第 N 周 · 周X · 今天几节课
        val todayCount = remember(state.courses, state.scheme, state.exceptions, today) {
            val sem = state.semester
            val scheme = state.scheme
            if (sem == null || scheme == null) 0
            else OccurrenceBuilder.buildForDate(today, sem, state.courses, state.exceptions, scheme).size
        }
        // 状态胶囊只写周次。
        // 之前课表页写成「第 2 周 · 11/16–11/22」，日期段把右侧的「回本周」和设置按钮
        // 挤到贴边，两个图标只能压小。日期本来就能从下面的星期行和左侧节次读出来，
        // 不必在顶栏再占位置。
        val capsule = if (tab == 0) "第 $week 周 · $weekday · $todayCount 节"
        else "第 $week 周"

        // 内容层：把「页头 + 页面」录进 GraphicsLayer，供玻璃折射。
        // 导航/弹层不在里面 —— 否则会自己折射自己。
        val contentBackdrop = rememberBackdropLayer()
        // 全局注册：所有玻璃面板（含 Dialog）都折射这一层
        DisposableEffect(contentBackdrop) {
            BackdropRegistry.current = contentBackdrop
            onDispose {
                if (BackdropRegistry.current === contentBackdrop) {
                    BackdropRegistry.current = null
                }
            }
        }
        GlassScaffold(settings = state.settings, contentBackdrop = contentBackdrop) {
            val haptics = rememberHaptics()

            Box(Modifier.fillMaxSize()) {
                // 一级页面切换：淡入 + 上移 1/30 屏，不是硬切（规范 8.2「位移小」）
                AnimatedContent(
                    targetState = tab,
                    modifier = Modifier
                        .zIndex(GlassZ.CONTENT)
                        // 叠层而非避让：导航浮在内容上层（半透明玻璃），内容铺满整屏。
                        // 之前用 padding(bottom = dock高度) 换来的是一大片空白，
                        // 还让周视图第 7-8 节被挤出可视区。底部可读性由
                        // ScheduleScreen 自身的 120dp 滚动余量 + 玻璃模糊保证。
                        .backdropSource(contentBackdrop)
                        .graphicsLayer { translationX = navDrag * 72f },
                    // 层级动效：旧页面「退后」（放大 1.5% + 淡出），新页面「抬起」（0.97 → 1）。
                    // 玻璃导航完全不动 —— 它是镜头，换了内容镜头不该跟着晃。
                    transitionSpec = {
                        (fadeIn(GlassMotion.springSnappy<Float>()) +
                            scaleIn(
                                initialScale = 0.97f,
                                animationSpec = GlassMotion.springSnappy<Float>()
                            ) +
                            slideInVertically(GlassMotion.springSnappy<IntOffset>()) { it / 40 })
                            .togetherWith(
                                fadeOut(GlassMotion.springSnappy<Float>()) +
                                    scaleOut(
                                        targetScale = 1.015f,
                                        animationSpec = GlassMotion.springSnappy<Float>()
                                    )
                            )
                    },
                    label = "tab"
                ) { t ->
                    Column(Modifier.fillMaxSize()) {
                        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
                        if (t == 0) {
                            TodayHeader(
                                date = today,
                                weekday = weekday,
                                capsule = capsule,
                                week = week,
                                totalWeeks = totalWeeks,
                                glass = glass,
                                onWeek = { vm.selectWeek(it) },
                                onImport = { importSheetOpen = true }
                            )
                        } else {
                            ScheduleHeader(
                                title = "课程表",
                                capsule = capsule,
                                week = week,
                                totalWeeks = totalWeeks,
                                glass = glass,
                                onWeek = { vm.selectWeek(it) },
                                onThisWeek = { vm.selectWeek(currentWeek) },
                                onSettings = { settingsOpen = true }
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            if (t == 0) {
                                TodayScreen(
                                    semester = state.semester,
                                    scheme = state.scheme,
                                    courses = state.courses,
                                    exceptions = state.exceptions,
                                    events = state.events,
                                    week = week,
                                    glass = glass,
                                    onAdd = { editing = null; editorOpen = true },
                                    onAddEvent = { title, s0, e0 -> vm.addEvent(title, today, s0, e0, "") },
                                    onDeleteEvent = { vm.deleteEvent(it) },
                                    onCourseClick = { id, day -> detailId = id; detailDay = day }
                                )
                            } else {
                                ScheduleScreen(
                                    settings = state.settings,
                                    scheme = state.scheme,
                                    courses = state.courses,
                                    week = week,
                                    totalWeeks = totalWeeks,
                                    onWeekChange = { vm.selectWeek(it) },
                                    onAdd = { editing = null; editorPreset = null; editorError = null; editorOpen = true },
                                    onAddAt = { day, section ->
                                        editing = null; editorPreset = day to section
                                        editorError = null; editorOpen = true
                                    },
                                    onCourseClick = { id, day -> detailId = id; detailDay = day },
                                    onMove = { id, d, s0, e0, dd, ds -> vm.moveBlock(id, d, s0, e0, dd, ds) },
                                    onResize = { id, d, s0, e0, ne -> vm.resizeBlock(id, d, s0, e0, ne) },
                                    onOpenTimeSettings = {
                                        wantTimeDisplay = true
                                        settingsOpen = true
                                    },
                                    // 例外日必须传给周视图：否则调课只在今日页生效，
                                    // 周视图看不到任何变化（P0-3）。
                                    exceptions = state.exceptions,
                                    semesterStartEpochDay = state.semester?.startEpochDay ?: 0L
                                )
                            }
                        }
                    }
                }

                // 底部停靠：药丸 + 导航在同一个 Column 里，由布局保证不重叠
                val sheetOpen = editorOpen || detailId != null
                AnimatedVisibility(
                    visible = !settingsOpen && !sheetOpen && !importState.isReview,
                    enter = fadeIn(GlassMotion.spring<Float>()) +
                        slideInVertically(GlassMotion.spring<IntOffset>(damping = 0.78f)) { it },
                    exit = fadeOut(tween(GlassMotion.COLOR_MS)) +
                        slideOutVertically(tween(GlassMotion.COLOR_MS)) { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .zIndex(GlassZ.NAV)
                ) {
                    BottomDock(
                        selected = tab,
                        glass = glass,
                        contentBackdrop = contentBackdrop,
                        onDragProgress = { navDrag = it },
                        onSelect = { haptics.tick(); vm.selectTab(it) },
                        onAdd = { editing = null; editorOpen = true },
                        showAdd = true
                    )
                }

// 浮层：显式抬到内容/导航之上（设置全屏页本身不是 Dialog）
                if (settingsOpen) {
                    SettingsOverlay(
                        state = state,
                        vm = vm,
                        glass = glass,
                        openTimeDisplay = wantTimeDisplay,
                        onTimeDisplayOpened = { wantTimeDisplay = false },
                        onBack = { settingsOpen = false },
                        onEditCourse = { editing = it; editorOpen = true }
                    )
                }

                if (editorOpen) {
                    CourseEditorOverlay(
                        state = state,
                        editing = editing,
                        presetDay = if (editing == null) editorPreset?.first else null,
                        presetSection = if (editing == null) editorPreset?.second else null,
                        glass = glass,
                        errorText = editorError,
                        onDismiss = { editorOpen = false; editorError = null },
                        onSave = { id, name, teacher, room, note, cat, color, credit, slots ->
                            vm.saveCourse(id, name, teacher, room, note, cat, color, credit, slots) { ok, msg ->
                                if (ok) {
                                    editorError = null
                                    editorOpen = false
                                    detailId = null
                                } else {
                                    editorError = msg
                                    vm.toast(msg)
                                }
                            }
                        }
                    )
                }

                // 每次都从最新 state 里取，移动 / 改时间后详情会跟着变
                val detailItem = detailId?.let { id -> state.courses.firstOrNull { it.course.id == id } }
                if (detailItem != null) {
                    CourseDetailOverlay(
                        item = detailItem,
                        week = week,
                        day = detailDay,
                        glass = glass,
                        contentBackdrop = contentBackdrop,
                        onDismiss = { detailId = null },
                        onEdit = { editing = detailItem; detailId = null; editorError = null; editorOpen = true },
                        onToggleStar = { vm.toggleStar(detailItem.course); detailId = null },
                        onCancelToday = { vm.cancelToday(today, detailItem.course.id, detailItem.course.name); detailId = null },
                        onFindFreeSlot = { vm.shiftCourseToFree(detailItem.course.id); detailId = null },
                        onDelete = { vm.deleteCourse(detailItem.course.id); detailId = null }
                    )
                }


                if (importSheetOpen) {
                    ImportSheet(
                        glass = glass,
                        onDismiss = { importSheetOpen = false },
                        onPickImage = { pickImport.launch(arrayOf("image/*")) },
                        onPickFile = { pickImport.launch(arrayOf("*/*")) },
                        onPaste = { text ->
                            importSheetOpen = false
                            importVm.parseText(
                                text,
                                ImportRepository.SOURCE_PASTE
                            )
                        },
                        // 上一次失败的原因：面板重开后仍然显示，直到下一次成功
                        errorText = importState.error
                    )
                }

                if (importState.isReview) {
                    ImportReviewScreen(
                        state = importState,
                        glass = glass,
                        onToggle = { importVm.toggle(it) },
                        onSelectAll = { importVm.selectAll(it) },
                        onToggleDoubts = { importVm.toggleDoubtsOnly() },
                        onSkipConflicts = { importVm.skipConflicts() },
                        onCancel = { importVm.cancel() },
                        onConfirm = { importVm.confirm() }
                    )
                }

                AnimatedVisibility(
                    // 面板正在显示时不出遮罩。
                    //
                    // ImportSheet 是 Dialog（独立窗口层），而这里的遮罩在主 composition
                    // 里，**遮罩盖不住 Dialog**。两者同时可见时，用户看到的是
                    // 「进度圈浮在导入面板背后、面板还亮着」—— 像是界面画错了。
                    //
                    // 正常流程里选完文件就会关面板（见 pickImport），这里是兜底。
                    visible = importState.isBusy && !importSheetOpen,
                    enter = fadeIn(tween(GlassMotion.BASE_MS)),
                    exit = fadeOut(tween(GlassMotion.BASE_MS)),
                    modifier = Modifier.zIndex(GlassZ.OVERLAY)
                ) {
                    ImportingOverlay(glass)
                }

                ToastHost(
                    message = toast,
                    // 无 Sheet 时底部是「药丸 + 导航」两层（约 62+12+50+18），提示条必须抬到它们上面
                    liftBottom = if (sheetOpen) 340.dp else 196.dp,
                    onTimeout = { vm.consumeToast() },
                    modifier = Modifier.align(Alignment.BottomCenter).zIndex(GlassZ.FEEDBACK)
                )
            }
        }
    }
}
