package com.kexi.timetable.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kexi.timetable.domain.model.SectionSlot
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.ui.components.SettingsRow
import com.kexi.timetable.ui.components.SettingsTopBar
import com.kexi.timetable.ui.components.clickableNoRipple
import com.kexi.timetable.ui.glass.BackdropImage
import com.kexi.timetable.ui.glass.EntranceItem
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pageEnterBack
import com.kexi.timetable.ui.glass.pageEnterForward
import com.kexi.timetable.ui.glass.pageExitBack
import com.kexi.timetable.ui.glass.pageExitForward
import com.kexi.timetable.ui.settings.*
import com.kexi.timetable.ui.vm.AppState
import com.kexi.timetable.ui.vm.MainViewModel
import kotlinx.coroutines.delay

/**
 * 设置：**盖在壁纸上的全屏 Sheet**，不是另起一页实底。
 *
 * 规范第六节：「深度设置 → 全屏 Sheet」「所有层级都在同一个 Compose 树里，
 * 用覆盖层表达。这让玻璃材质可以跨层连续（背景始终是同一张壁纸）」。
 * 所以这里只压一层薄遮罩，卡片仍是玻璃，进出场走 420ms 上滑。
 */
@Composable
fun SettingsScreen(
    state: AppState,
    vm: MainViewModel,
    glass: GlassStyle,
    openTimeDisplay: Boolean = false,
    onTimeDisplayOpened: () -> Unit = {},
    onBack: () -> Unit = {},
    onEditCourse: (CourseWithSlots) -> Unit = {}
) {
    // 设置页唯一的 ViewModel → 窄接口装配点，子页只依赖各自需要的能力
    val actions = VmSettingsActions(vm)
    var group by remember { mutableStateOf<SettingsGroup?>(null) }
    // 时间弹层放在根层：放进可滚动 Column 里会拿不到全屏尺寸，弹不出来
    var editSlot by remember { mutableStateOf<SectionSlot?>(null) }
    var pickDuration by remember { mutableStateOf(false) }
    var pickBreak by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    // 「直达」标记：从课表左侧时间栏进来时，用户是先看到课表、直接落到时间页，
    // 中间**没有**经过设置首页。返回就应该直接回课表，不该凭空多出一层设置首页。
    // 正常从齿轮图标进来时该标记为 false，返回行为保持原样（分组 → 首页 → 关闭）。
    var directEntry by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { shown = true }
    LaunchedEffect(closing) {
        if (closing) {
            delay(GlassMotion.SHEET_MS.toLong())
            onBack()
        }
    }
    // 点课表左侧时间栏时，直接落到「时间与显示」
    LaunchedEffect(openTimeDisplay) {
        if (openTimeDisplay) {
            directEntry = true
            group = SettingsGroup.TIME_DISPLAY
            onTimeDisplayOpened()
        }
    }
    // 一旦用户自己导航到别的分组，「直达」就不成立了（他此时确实身处分组树里），
    // 返回要按常规逐级退。放在这里统一维护，避免每个入口都记得清标记。
    LaunchedEffect(group) {
        if (group != SettingsGroup.TIME_DISPLAY) directEntry = false
    }

    fun back() {
        val straightOut = directEntry && group == SettingsGroup.TIME_DISPLAY
        if (group == null || straightOut) closing = true else group = null
    }
    BackHandler { back() }

    AnimatedVisibility(
        visible = shown && !closing,
        enter = slideInVertically(tween(GlassMotion.SHEET_MS, easing = GlassMotion.Emphasized)) { it } +
            fadeIn(tween(GlassMotion.COLOR_MS)),
        exit = slideOutVertically(tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard)) { it } +
            fadeOut(tween(GlassMotion.COLOR_MS))
    ) {
        Box(Modifier.fillMaxSize()) {
            // 重绘壁纸挡住下层页面，再压一层薄遮罩保证文字可读
            BackdropImage()
            // 只留一层很薄的压暗：0.46 的实色面纱会把玻璃全糊掉，看着就是纯色页
            // 必须吃掉点击：否则点标题/空白会**穿透**到下面的课表（实测会弹出周次选择）
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.12f))
                    .clickableNoRipple {}
            )
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
                SettingsTopBar(
                    title = group?.title ?: "设置",
                    subtitle = group?.subtitle,
                    onBack = { back() }
                )
                // 分组切换：前进从右侧来、返回从左侧来，淡入 + 小位移
                AnimatedContent(
                    targetState = group,
                    transitionSpec = {
                        val forward = (targetState?.ordinal ?: -1) > (initialState?.ordinal ?: -1)
                        if (forward) pageEnterForward() togetherWith pageExitForward()
                        else pageEnterBack() togetherWith pageExitBack()
                    },
                    label = "settingsGroup"
                ) { g ->
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 4.dp, bottom = 40.dp)
                    ) {
                        when (g) {
                            null -> SettingsGroup.entries.forEachIndexed { i, item ->
                                // 首页六行按 45ms 递进铺开
                                EntranceItem(i) {
                                    SettingsRow(item.title, item.subtitle, glass) { group = item }
                                }
                            }
                            SettingsGroup.SEMESTER -> SemesterPage(state, actions, glass)
                            SettingsGroup.PERSONALIZE -> PersonalizePage(state, actions, state.settings, glass)
                            SettingsGroup.TIME_DISPLAY -> TimeDisplayPage(
                                state, actions, state.settings, glass,
                                onEditSlot = { editSlot = it },
                                onPickDuration = { pickDuration = true },
                                onPickBreak = { pickBreak = true }
                            )
                            SettingsGroup.REMINDER -> ReminderPage(state, actions, state.settings, glass)
                            SettingsGroup.COURSES -> CoursesPage(state, actions, glass, onEditCourse)
                            SettingsGroup.DATA -> DataPage(state, actions, glass)
                        }
                    }
                }
            }

            // ---- 时间弹层（根层，盖住整页）----
            val scheme = state.scheme
            editSlot?.let { sl ->
                TimeRangeSheet(
                    title = "第 ${sl.idx} 节课",
                    startMinute = sl.startMinute,
                    endMinute = sl.endMinute,
                    glass = glass,
                    onDismiss = { editSlot = null },
                    onConfirm = { st, en ->
                        if (scheme != null) {
                            // 「顺延只在各自的时间段」：算出这一节所属组的最后一节，
                            // 平移越不过这个边界。改上午的课不会把下午的课一起推走。
                            val m = state.settings.morningCount
                            val a = state.settings.afternoonCount
                            val total = scheme.slotCount
                            val groupLast = when {
                                sl.idx <= m -> m
                                sl.idx <= m + a -> m + a
                                else -> total
                            }.coerceAtLeast(sl.idx)
                            actions.saveScheme(
                                scheme.withSlotTime(
                                    sl.idx,
                                    newStart = st,
                                    newEnd = en,
                                    groupLastIdx = groupLast
                                )
                            )
                        } else {
                            actions.toast("✗ 节次方案还没加载，请稍后再试")
                        }
                        editSlot = null
                    }
                )
            }
            if (pickDuration && scheme != null) {
                val items = (5..180 step 5).map { "$it 分钟" }
                SingleWheelSheet(
                    title = "单节课程时长",
                    items = items,
                    selectedIndex = ((scheme.sectionMinutes - 20) / 5).coerceIn(0, items.lastIndex),
                    glass = glass,
                    onDismiss = { pickDuration = false },
                    onConfirm = { i ->
                        actions.saveScheme(
                            scheme.copy(uniform = true, slots = emptyList(), sectionMinutes = 20 + i * 5)
                        )
                        pickDuration = false
                    }
                )
            }
            if (pickBreak && scheme != null) {
                val items = (0..120 step 5).map { "$it 分钟" }
                SingleWheelSheet(
                    title = "课间休息时长",
                    items = items,
                    selectedIndex = (scheme.breakMinutes / 5).coerceIn(0, items.lastIndex),
                    glass = glass,
                    onDismiss = { pickBreak = false },
                    onConfirm = { i ->
                        actions.saveScheme(
                            scheme.copy(uniform = true, slots = emptyList(), breakMinutes = i * 5)
                        )
                        pickBreak = false
                    }
                )
            }
        }
    }
}