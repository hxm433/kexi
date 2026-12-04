package com.kexi.timetable.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.kexi.timetable.domain.model.Category
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekDayNames
import com.kexi.timetable.ui.components.clickableNoRipple
import com.kexi.timetable.ui.glass.BackdropLayer
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.ui.theme.categoryAccent

/**
 * 点课程块弹出的详情：信息 + 四个动作（编辑 / 收藏 / 今天停课 / 删除）。
 *
 * 规范第六节：二级详情用**底部 Sheet 上滑**，420ms `cubic-bezier(.2,.9,.2,1)`；
 * 第七节：**卡片向下滑动**关闭。这两条之前都没做——弹窗是直接出现的，也拖不动。
 */
@Composable
fun CourseDetailSheet(
    item: CourseWithSlots,
    week: Int,
    day: Int,
    glass: GlassStyle,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onToggleStar: () -> Unit,
    onCancelToday: () -> Unit,
    onFindFreeSlot: () -> Unit,
    onDelete: () -> Unit,
    /** 内容层：弹层折射下面的课表（真液态玻璃） */
    contentBackdrop: BackdropLayer? = null
) {
    val c = item.course
    // 本周、且是点进来的那一天生效的那一段：换老师 / 换教室都体现在这里
    val active = item.slots.firstOrNull { week in it.mask && it.dayOfWeek == day }
        ?: item.slots.firstOrNull { week in it.mask }
    val teacher = active?.teacherOverride?.takeIf { it.isNotBlank() } ?: c.teacher
    val room = active?.roomOverride?.takeIf { it.isNotBlank() } ?: c.room

    val slotLines = item.slots
        .sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }))
        .joinToString("\n") { s ->
            // 用统一入口：越界的 dayOfWeek 返回 "?"，不再抛 StringIndexOutOfBounds
            val d = WeekDayNames.single(s.dayOfWeek)
            // 每段都显示"这一段实际生效"的老师和教室，而不是只显示覆盖值
            val t = s.teacherOverride?.takeIf { it.isNotBlank() } ?: c.teacher
            val r = s.roomOverride?.takeIf { it.isNotBlank() } ?: c.room
            val extra = listOfNotNull(t.takeIf { it.isNotBlank() }, r.takeIf { it.isNotBlank() })
                .joinToString(" · ")
            "周$d ${s.startSection}-${s.endSection} 节 · 第 ${s.mask.display()} 周" +
                if (extra.isNotBlank()) " · $extra" else ""
        }

    val scope = rememberCoroutineScope()
    var dragJob: kotlinx.coroutines.Job? = remember { null }
    val density = LocalDensity.current
    // enter：入场位移（从屏幕下方滑上来）；drag：下拉关闭的跟手位移
    val enter = remember { Animatable(700f) }
    val drag = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enter.animateTo(0f, tween(GlassMotion.SHEET_MS, easing = GlassMotion.Emphasized))
    }
    BackHandler { onDismiss() }

    // 72dp ≈ 一根手指自然下滑的距离；原来设 96dp，实测拖 250px（95dp）还差一点，很难触发
    val dismissAt = with(density) { 72.dp.toPx() }

    fun close() {
        scope.launch {
            drag.animateTo(drag.value + 260f, tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard))
            onDismiss()
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 不再重绘壁纸：那样会把下层课表整个盖成一片空白（用户：「上方全是空白」）。
        // 不压暗：浮层下面直接透出课表（用户口径：液态玻璃不压暗、不加阴影）。
        // 遮罩是**兄弟节点**：如果它是 Sheet 的父节点，内层就得再套一个 clickable 来吞点击，
        // 而那个 clickable 会把 down 事件吃掉，下拉关闭就永远触发不了。
        Box(
            Modifier
                .fillMaxSize()
                // 用户口径：玻璃浮层不压暗；只保留点击层用于关闭。
                .clickableNoRipple(onDismiss)
        )
        GlassPanel(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                // lambda 重载：enter/drag 是动画状态，在放置阶段读取可避免每帧重组
                .offset { IntOffset(0, (enter.value + drag.value).roundToInt()) }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (drag.value > dismissAt) close()
                            else scope.launch {
                                drag.animateTo(0f, tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard))
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                drag.animateTo(0f, tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard))
                            }
                        }
                    ) { _, delta ->
                        // 取消上一次 snap，避免高频拖动堆积协程；Animatable.snapTo 本身会中断未完动画
                        dragJob?.cancel()
                        dragJob = scope.launch {
                            drag.snapTo((drag.value + delta).coerceAtLeast(0f))
                        }
                    }
                },
            style = glass.copy(cornerRadiusPx = 30f * 3),
            contentBackdrop = contentBackdrop
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 18.dp)
            ) {
                // 拖动把手
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 14.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
                        .height(4.dp)
                        .fillMaxWidth(0.12f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .padding(end = 10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(categoryAccent(c.category))
                            .height(34.dp)
                            .fillMaxWidth(0.012f)
                    )
                    Column {
                        Text(c.name, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            listOfNotNull(
                                Category.label(c.category),
                                teacher.takeIf { it.isNotBlank() },
                                room.takeIf { it.isNotBlank() }
                            ).joinToString(" · ") +
                                if (active != null && (teacher != c.teacher || room != c.room)) "（第 $week 周）" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(slotLines, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                if (c.credit > 0f) {
                    Text(
                        "${c.credit} 学分",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (c.note.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(c.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Spacer(Modifier.height(18.dp))
                // 3 × 2 等宽网格：原来是「上排 2 个、下排 3 个」，
                // 两排按钮宽度不一致，看着像两套网格拼在一起
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetAction("编辑", onEdit, Modifier.weight(1f))
                    SheetAction(if (c.starred) "取消收藏" else "收藏", onToggleStar, Modifier.weight(1f))
                    SheetAction("今天停课", onCancelToday, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 时间冲突时不用自己一格一格试：直接找最近的空档
                    SheetAction("找空档", onFindFreeSlot, Modifier.weight(1f))
                    SheetAction("删除", onDelete, Modifier.weight(1f), danger = true)
                    // 原来只能下拉或返回键关，很多人第一反应是找一个「关闭」
                    SheetAction("关闭", onDismiss, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SheetAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false
) {
    val haptics = rememberHaptics()
    Box(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (danger) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
            )
            .pressable {
                if (danger) haptics.confirm() else haptics.tick()
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = if (danger) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
        )
    }
}
