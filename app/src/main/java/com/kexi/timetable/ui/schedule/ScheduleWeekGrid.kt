package com.kexi.timetable.ui.schedule

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import com.kexi.timetable.data.prefs.Settings
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionSlot
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekDayNames
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.ui.components.clickableNoRipple
import com.kexi.timetable.ui.components.EmptyState
import com.kexi.timetable.ui.glass.rememberHaptics

private val DAY_LABELS = WeekDayNames.SINGLE.map { it.toString() }

/**
 * 左侧时间栏宽度。
 *
 * 54dp 是早期按「节次 + 时间两行竖排」估算的，实测内容只有 24dp 宽
 * （"08:00" 在 8.5sp 下约 24dp；休息时段的「午休」在 9sp 下约 18dp），
 * 右侧近 30dp 全是空白，等于把 7 天每列各挤掉约 4dp。
 * 收到 40dp 后仍留 16dp 余量，可容纳约 1.6 倍系统字体放大。
 */
private val TIME_COL_WIDTH = 40.dp

/**
 * 星期行 + 7 列网格 + 课程块。
 *
 * 无状态渲染：翻页、拖动预览、列宽等状态都由 [ScheduleScreen] 持有并显式传入。
 */
@Composable
internal fun ScheduleWeekGrid(
    settings: Settings,
    courses: List<CourseWithSlots>,
    exceptions: List<DayException>,
    semesterStartEpochDay: Long,
    totalWeeks: Int,
    week: Int,
    slots: List<SectionSlot>,
    sections: Int,
    cellH: Dp,
    pagerState: PagerState,
    gridFade: Animatable<Float, AnimationVector1D>,
    hover: HoverTarget?,
    onHover: (HoverTarget?) -> Unit,
    colWidthPx: Float,
    onColWidth: (Float) -> Unit,
    onWeekChange: (Int) -> Unit,
    onAdd: () -> Unit,
    onAddAt: (Int, Int) -> Unit,
    onCourseClick: (Long, Int) -> Unit,
    onMove: (Long, Int, Int, Int, Int, Int) -> Unit,
    onResize: (Long, Int, Int, Int, Int) -> Unit,
    onOpenTimeSettings: () -> Unit
) {
    // 顶部是**固定布局行**，不再是盖在课表上的浮层：
    // 去掉玻璃底板之后如果还让它浮着，滚动的课程块会从周次数字下面穿过去，
    // 两行字直接叠在一起。固定占位后上下列各归各位。
    Column(Modifier.fillMaxSize()) {
        // ── 星期行 ──
        // 原来这里还有一条横向滚动的周次数字条（13 14 15 … 20），
        // 和顶栏胶囊里的「第 2 周」是同一件事的两种画法，等于把周次显示了两遍，
        // 还平白吃掉一整行高度。现在周次只在顶栏胶囊里出现，点它开下拉；
        // 这里只留星期行，直接贴着课表格子。
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 2.dp)) {
            // 星期行与课表格子共用同一套列宽：同一次横向内缩 + 同样的 TIME_COL_WIDTH，
            // 每一格才能和下面的列对齐。
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(TIME_COL_WIDTH))
                DAY_LABELS.forEach { d ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            text = d,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .graphicsLayer { alpha = gridFade.value },
            beyondViewportPageCount = 1
        ) { page ->
            val pageWeek = page + 1
            // 例外日按「周」折算一次；courses 或 exceptions 变了才重算。
            val wb = remember(courses, pageWeek, exceptions, semesterStartEpochDay) {
                buildWeekBlocks(
                    courses = courses,
                    week = pageWeek,
                    exceptions = if (semesterStartEpochDay == 0L) {
                        WeekExceptions.NONE
                    } else {
                        weekExceptions(
                            exceptions = exceptions,
                            courses = courses,
                            week = pageWeek,
                            semesterStartEpochDay = semesterStartEpochDay,
                            totalWeeks = totalWeeks
                        )
                    }
                )
            }
            val pageEmpty = wb.current.values.all { it.isEmpty() }
            if (pageEmpty) {
                // 空周也要能滑走、也能加课，所以同样占满一页。
                // 这里**不套玻璃**：空态是课表这一层的内容，不是悬浮元素。
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp)
                        .padding(top = 10.dp)
                ) {
                    EmptyState(
                        title = "第 $pageWeek 周还没有课",
                        subtitle = "左右滑动切换周次，或者直接加一门",
                        actionLabel = "添加课程",
                        onAction = onAdd
                    )
                }
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp)
                        .padding(top = 6.dp)
                ) {
            // 网格线：整张表**只画一次**（以前每格一个 0.5dp 边框 Box，84 个可组合项，
            // 而且压在玻璃上「线 vs 底」亮度差只有 0–3，等于没有格子）。
            //
            // 关键：**不铺底板**。课表要浮在壁纸上，格子靠线划分；
            // 一旦铺一层半透明/不透明的 sheet，整页就变成白纸，
            // 液态玻璃和底部的悬浮导航全被毁掉（用户反馈：「这个就是一坨屎」）。
            val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
            // 浅色壁纸偏亮 → 用墨色线；深色壁纸 → 用白色线
            val rowLineColor = MaterialTheme.colorScheme.outline.copy(alpha = if (light) 0.40f else 0.30f)
            val colLineColor = MaterialTheme.colorScheme.outline.copy(alpha = if (light) 0.52f else 0.40f)

            // 课表**不套玻璃**。液态玻璃是「悬浮元素折射下面的内容」，
            // 而整张课表如果自己就是玻璃，它下面只有一张纯渐变壁纸 ——
            // 没有结构可折射，shader 再对也只能折射出一片磨砂色，
            // 看起来就是「一层纯色涂层」（用户的原话）。
            // 正确分工：课表是内容层（透明网格 + 课程块），玻璃留给悬浮导航 / 弹层。
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val timeCol = TIME_COL_WIDTH.toPx()
                        val colPx = (size.width - timeCol) / 7f
                        val rowH = cellH.toPx()
                        val hair = 1.2.dp.toPx()   // 1dp 在高密度屏上只有 2~3 像素，细得几乎看不见
                        // 玻璃上刻一道线：深浅两条叠出「压痕」，单靠一根线在壁纸上太弱
                        val groove = if (light) Color.White.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f)
                        // 横线只画在 7 列上，别切进左边的「第几节 / 时间」
                        for (r in 1 until sections) {
                            val y = r * rowH
                            drawLine(rowLineColor, Offset(timeCol, y), Offset(size.width, y), hair)
                            drawLine(groove, Offset(timeCol, y + hair), Offset(size.width, y + hair), hair * 0.6f)
                        }
                        // 竖线：时间列与周一之间也补一条，两边才封口
                        for (i in 0..7) {
                            val x = timeCol + colPx * i
                            drawLine(colLineColor, Offset(x, 0f), Offset(x, size.height), hair)
                            drawLine(groove, Offset(x + hair, 0f), Offset(x + hair, size.height), hair * 0.6f)
                        }
                    }
            ) {
                val dayCol = (maxWidth - TIME_COL_WIDTH) / 7
                Row(Modifier.fillMaxWidth()) {
                    TimeColumn(slots, cellH, sections, onOpenTimeSettings)

                    for (day in 1..7) {
                        val cellPx = with(LocalDensity.current) { cellH.toPx() }
                        Box(
                            Modifier
                                .weight(1f)
                                .height(cellH * sections)
                                .padding(horizontal = 2.dp)
                                // 点空白格 = 带星期/节次直接开编辑面板（课程块在上层，会先吃掉点击）
                                .pointerInput(day, cellPx, sections) {
                                    detectTapGestures { off ->
                                        onAddAt(day, sectionAtY(off.y, cellPx, sections))
                                    }
                                }
                                .onSizeChanged {
                                    // 旋转 / 分屏后宽度会变，不能只在 0 的时候赋值
                                    val w = it.width.toFloat()
                                    if (w != colWidthPx) onColWidth(w)
                                }
                        ) {
                            if (settings.showOtherWeekCourse) {
                                wb.of(day, ghost = true).forEach { g ->
                                    // 本周有课的位置不再画灰块，避免叠在一起
                                    if (wb.of(day, ghost = false).none { it.start <= g.end && g.start <= it.end }) {

                                        CourseBlock(
                                            block = g,
                                            day = day,
                                            cellH = cellH,
                                            colWidthPx = colWidthPx,
                                            ghost = true,
                                            showTeacher = settings.showTeacher,
                                            showRoom = settings.showRoom,
                                            showWeeks = settings.showWeeks,
                                            cornerRadius = settings.cornerRadius.dp,
                                            // 灰块是「别的周的课」：点了直接跳到它真正上的那一周，
                                            // 比什么都不做有用（原来 onClick = {} 是死点击）
                                            onClick = {
                                                nearestWeekOf(g.mask, pageWeek)?.let { w ->
                                                    if (w != week) onWeekChange(w)
                                                }
                                            },
                                            onMove = { _, _ -> },
                                            onResize = { _ -> },
                                            modifier = Modifier
                                                .offset {
                                                    IntOffset(
                                                        0,
                                                        (cellH * (g.start - 1) + 2.dp).roundToPx()
                                                    )
                                                }
                                                .fillMaxWidth()
                                                .height(cellH * g.span - 4.dp)
                                        )
                                    }
                                }
                            }

                            wb.of(day, ghost = false).forEach { b ->
                                // 位置一变整块状态重建：偏移和基座在同一次重组里归零，不会闪
                                key(b.courseId, b.start, day) {
                                    CourseBlock(
                                        block = b,
                                        day = day,
                                        cellH = cellH,
                                        colWidthPx = colWidthPx,
                                        sectionCount = sections,
                                        showTeacher = settings.showTeacher,
                                        showRoom = settings.showRoom,
                                        showWeeks = settings.showWeeks,
                                        cornerRadius = settings.cornerRadius.dp,
                                        onClick = { onCourseClick(b.courseId, day) },
                                        onMove = { dd, ds -> onMove(b.courseId, day, b.start, b.end, dd, ds) },
                                        onResize = { newEnd -> onResize(b.courseId, day, b.start, b.end, newEnd) },
                                        onPreview = { onHover(it) },
                                        modifier = Modifier
                                            .offset {
                                                IntOffset(
                                                    0,
                                                    (cellH * (b.start - 1) + 2.dp).roundToPx()
                                                )
                                            }
                                            .fillMaxWidth()
                                            .height(cellH * b.span - 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 吸附预览挂在表格层最后一个子项：zIndex 只在同一个父节点内比较，
                // 留在列里时会被「后画的列」盖住（从周三往回拖到周一最明显）。
                // 提到这一层，才真正是「虚线框在课程卡片之上」。
                hover?.let { h ->
                    SnapPreview(
                        modifier = Modifier
                            // 虚线框必须盖在课程卡片之上：它挂在表格层（课程块在列里），
                            // 靠「后画」压住还不够 —— 拖动中的卡片会带阴影抬起来，
                            // 这里再给一个 zIndex 双保险。
                            .zIndex(10f)
                            .offset(
                                x = TIME_COL_WIDTH + dayCol * (h.day - 1) + 2.dp,
                                y = cellH * (h.start - 1) + 2.dp
                            )
                            .width(dayCol - 4.dp)
                            .height(cellH * (h.end - h.start + 1) - 4.dp)
                    )
                }
            }
                    // 给悬浮导航留位置
                    Spacer(Modifier.height(120.dp))
                }
            }
        }
    }
}

/** 左侧时间栏：节次 / 开始 / 结束，整列可点 → 跳到「时间与显示」。 */
@Composable
private fun TimeColumn(
    slots: List<SectionSlot>,
    cellH: Dp,
    sections: Int,
    onClick: () -> Unit
) {
    // 系统字体放大时，三行（节次 / 开始 / 结束）在固定格高里放不下，
    // "08:45" 会被下一格的边界切掉半截。宽度收窄不影响行高，
    // 所以这是 54dp 时代就存在的旧问题。
    // 处理：字体倍数 ≥1.3 时退化成两行（只留「节次 + 开始时间」），
    // 结束时间本来就只是辅助信息，丢掉它换整列不错位、不裁字。
    val fontScale = LocalDensity.current.fontScale
    val showEnd = fontScale < 1.3f

    val haptics = rememberHaptics()
    // 只渲染**课节**。午休（KIND_BREAK）不是一个节次，不能占一格 ——
    // 它的存在只体现为「后面的课时间往后推」，以及时间栏里的一条窄标注。
    // 之前的实现把 BREAK 也当一格画，用户看到的是「午休占了一节」，
    // 而且网格行数比 `cellH * sectionCount` 多一行，最后一行还会被裁掉。
    val sectionSlots = slots.filter { it.kind == SectionSlot.KIND_SECTION }
    Column(Modifier.width(TIME_COL_WIDTH)) {
        if (sectionSlots.isEmpty()) {
            // 方案还没加载：留空也要占位，否则 7 列会顶到最左边
            Box(Modifier.height(cellH * sections).width(TIME_COL_WIDTH))
            return@Column
        }
        sectionSlots.forEach { s ->
            // 午休不再有任何视觉痕迹：上午/下午/晚上之间既没有格子、没有标注，
            // 也没有占位行。组间的空档只体现在时间数字的跳跃（11:30 → 14:00）。
            Box(
                Modifier
                    .height(cellH)
                    .width(TIME_COL_WIDTH)
                    .clip(RoundedCornerShape(8.dp))
                    .clickableNoRipple(onClick)
            ) {
                // clipToBounds：万一字体再往上放，溢出的半个字也只会被裁在本格内，
                // 不会盖到相邻节次的数字上（那才是真正读不出信息的坏结果）。
                Column(
                    Modifier
                        .padding(top = 2.dp)
                        .clipToBounds()
                ) {
                    // 三行都是单行硬约束：列宽收到 40dp 后，若系统字体放大到
                    // 1.5 倍以上，"08:00" 会尝试折成两行，把一格撑成 4 行高，
                    // 整列节次高度就和右侧课表错位了。宁可裁字，也不要错位。
                    Text(
                        text = if (s.kind != 0 && s.label.isNotBlank()) s.label else "${s.idx}",
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = WeekMath.formatMinute(s.startMinute),
                        fontSize = 8.5.sp,
                        lineHeight = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f)
                    )
                    if (showEnd) {
                        Text(
                            text = WeekMath.formatMinute(s.endMinute),
                            fontSize = 8.5.sp,
                            lineHeight = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 拖动中的吸附预览：虚线框 + 12% 填充。
 *
 * 位置和尺寸全由调用方通过 [modifier] 给：这一层已经不在列里，而是挂在整张表上
 * （否则会被后画的列盖住），所以不能自己拿 cellH 算 offset。
 * 先画填充再画描边 —— 反过来的话半透明填充会把虚线糊掉一层。
 */
@Composable
private fun SnapPreview(modifier: Modifier = Modifier) {
    val stroke = MaterialTheme.colorScheme.primary
    Box(
        modifier.drawBehind {
            val radius = CornerRadius(13.dp.toPx())
            drawRoundRect(color = stroke.copy(alpha = 0.12f), cornerRadius = radius)
            drawRoundRect(
                color = stroke.copy(alpha = 0.95f),
                cornerRadius = radius,
                style = Stroke(
                    width = 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 7f))
                )
            )
        }
    )
}