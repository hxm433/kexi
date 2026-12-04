package com.kexi.timetable.ui.schedule

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import com.kexi.timetable.data.prefs.Settings
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.SectionSlot
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassMotionSpec

/**
 * 周视图：左侧时间栏 + 7 列网格 + 课程块。
 *
 * 整周的块只算一次（[buildWeekBlocks]），7 个格子共享结果，
 * 而不是每个格子各扫一遍全表。
 */
@Composable
fun ScheduleScreen(
    settings: Settings,
    scheme: SectionScheme?,
    courses: List<CourseWithSlots>,
    week: Int,
    totalWeeks: Int,
    onWeekChange: (Int) -> Unit,
    onAdd: () -> Unit,
    onAddAt: (Int, Int) -> Unit = { _, _ -> },
    onCourseClick: (Long, Int) -> Unit,
    onMove: (Long, Int, Int, Int, Int, Int) -> Unit,
    onResize: (Long, Int, Int, Int, Int) -> Unit,
    onOpenTimeSettings: () -> Unit,
    /**
     * 例外日（停课 / 调课 / 补课）。
     *
     * 周视图原来**完全不感知**例外：`buildWeekBlocks` 只遍历原始 slot。
     * 结果是在今日页调课成功、滑到周视图却看不到任何变化 ——
     * 调走的课还在原位，补入的课根本不出现。这两个参数把它们接上。
     */
    exceptions: List<DayException> = emptyList(),
    semesterStartEpochDay: Long = 0L
) {
    val cellH = settings.cellHeight.dp
    val slots = remember(scheme) { scheme?.effectiveSlots() ?: emptyList() }
    // 行数只数**课节**。午休不是一行 —— 它只体现为「后面的课时间推后」
    // 与时间栏里的一条窄标注。
    //
    // 曾经用 slots.size（含 BREAK）：插过午休后这里变成 13，而网格只画 12 行，
    // 容器高度多算一格，底部凭空多出一条空白，7 列也因此和右侧对不齐。
    val sections = remember(slots) {
        slots.count { it.kind == SectionSlot.KIND_SECTION }.coerceAtLeast(1)
    }
    var colWidthPx by remember { mutableFloatStateOf(0f) }
    // 拖动中的目标格：虚线框提示「会吸到这里」
    var hover by remember { mutableStateOf<HoverTarget?>(null) }
    // 左右滑动切周：整张表放进 Pager，一页一周。
    // 以前只有顶部周次条能切，手指在表上横滑完全没有反应。
    val pagerState = rememberPagerState(
        initialPage = (week - 1).coerceIn(0, (totalWeeks - 1).coerceAtLeast(0))
    ) { totalWeeks.coerceAtLeast(1) }
    val weekNow by rememberUpdatedState(week)

    // 点周次条 → 翻页
    LaunchedEffect(week) {
        val target = (week - 1).coerceIn(0, (totalWeeks - 1).coerceAtLeast(0))
        if (pagerState.currentPage != target) pagerState.animateScrollToPage(target)
    }
    // 滑动翻页 → 回写当前周（顶部周次条跟着走）
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { p -> if (p + 1 != weekNow) onWeekChange(p + 1) }
    }

    // 周切换：整块网格淡入，而不是硬切（规范 8.3「周切换 = 列表淡入」）
    val gridFade = remember { Animatable(1f) }
    LaunchedEffect(week) {
        gridFade.snapTo(0.25f)
        gridFade.animateTo(1f, GlassMotion.of(settings.animeEnabled, tween(GlassMotionSpec.FADE_MS)))
    }

    ScheduleWeekGrid(
        settings = settings,
        courses = courses,
        exceptions = exceptions,
        semesterStartEpochDay = semesterStartEpochDay,
        totalWeeks = totalWeeks,
        week = week,
        slots = slots,
        sections = sections,
        cellH = cellH,
        pagerState = pagerState,
        gridFade = gridFade,
        hover = hover,
        onHover = { hover = it },
        colWidthPx = colWidthPx,
        onColWidth = { colWidthPx = it },
        onWeekChange = onWeekChange,
        onAdd = onAdd,
        onAddAt = onAddAt,
        onCourseClick = onCourseClick,
        onMove = onMove,
        onResize = onResize,
        onOpenTimeSettings = onOpenTimeSettings
    )
}