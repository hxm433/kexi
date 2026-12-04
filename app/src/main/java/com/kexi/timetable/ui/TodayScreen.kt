package com.kexi.timetable.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.time.LocalDate
import com.kexi.timetable.domain.model.CalendarEvent
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.Occurrence
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.schedule.OccurrenceBuilder
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.ui.components.EmptyState
import com.kexi.timetable.ui.glass.EntranceItem
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassMotionSpec
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.ui.theme.categoryAccent
import com.kexi.timetable.ui.theme.courseColor
import com.kexi.timetable.ui.theme.Palette
import com.kexi.timetable.ui.theme.contrastOn

/**
 * 今天页：只吃自己需要的数据，不再接收整个 AppState。
 *
 * 「下一节」和时间倒计时都跟着 [rememberNowMinute] 走，所以停留在这页时数字会自己变。
 */
@Composable
fun TodayScreen(
    semester: Semester?,
    scheme: SectionScheme?,
    courses: List<CourseWithSlots>,
    exceptions: List<DayException>,
    events: List<CalendarEvent>,
    week: Int,
    glass: GlassStyle,
    onAdd: () -> Unit,
    onAddEvent: (String, Int, Int) -> Unit,
    onDeleteEvent: (Long) -> Unit,
    onCourseClick: (Long, Int) -> Unit = { _, _ -> }
) {
    val today = rememberToday()
    val nowMinute = rememberNowMinute()
    val occurrences = remember(today, semester, courses, exceptions, scheme) {
        if (scheme == null || semester == null) emptyList()
        else OccurrenceBuilder.buildForDate(today, semester, courses, exceptions, scheme)
    }
    val next = occurrences.firstOrNull { it.endMinute > nowMinute }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
    ) {
        // 日期 / 周次 / 节数已经在顶栏和状态胶囊里了，这里不再重复
        Spacer(Modifier.height(6.dp))

        if (next != null) {
            EntranceItem(0) { NextCard(next, nowMinute, glass) { onCourseClick(next.courseId, next.dayOfWeek) } }
            Spacer(Modifier.height(16.dp))
        }

        if (occurrences.isEmpty()) {
            GlassPanel(Modifier.fillMaxWidth(), glass.copy(cornerRadiusPx = 72f)) {
                EmptyState(
                    title = "今天没有课",
                    subtitle = "去添加一门，或者切到别的周看看",
                    actionLabel = "添加课程",
                    onAction = onAdd
                )
            }
        } else {
            // stagger 45ms：列表"铺开"而不是一次性出现
            occurrences.forEachIndexed { i, o ->
                EntranceItem(if (next != null) i + 1 else i) { DayRow(o, nowMinute, glass) { onCourseClick(o.courseId, o.dayOfWeek) } }
                Spacer(Modifier.height(10.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
        EntranceItem(occurrences.size + 1) {
            TodayEvents(today, events, glass, onAddEvent, onDeleteEvent)
        }
        Spacer(Modifier.height(100.dp))
    }
}

@Composable
private fun TodayEvents(
    today: LocalDate,
    events: List<CalendarEvent>,
    glass: GlassStyle,
    onAddEvent: (String, Int, Int) -> Unit,
    onDeleteEvent: (Long) -> Unit
) {
    val epochDay = today.toEpochDay()
    val todayEvents = remember(events, epochDay) {
        events.filter { it.dateEpochDay == epochDay }.sortedBy { it.startMinute }
    }
    var adding by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()

    GlassPanel(Modifier.fillMaxWidth(), glass.copy(cornerRadiusPx = 60f)) {
        Column(Modifier.padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("今日日程", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .pressable { haptics.tick(); adding = true }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("+ 日程", style = MaterialTheme.typography.labelMedium, color = contrastOn(MaterialTheme.colorScheme.surfaceContainerHigh))
                }
            }
            if (todayEvents.isEmpty()) {
                Text(
                    "今天还没有日程，加一条备忘或自习计划",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            } else {
                todayEvents.forEach { e ->
                    // 新增的日程要"落进来"，不是突然出现
                    EntranceItem(0) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            WeekMath.formatMinute(e.startMinute),
                            Modifier.width(48.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = Palette.SageLight
                        )
                        Text(
                            e.title,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .pressable { haptics.confirm(); onDeleteEvent(e.id) }
                                .padding(6.dp)
                        ) {
                            Text("✕", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    }
                }
            }
        }
    }

    if (adding) {
        EventDialog(
            glass = glass,
            onDismiss = { adding = false },
            onSave = { title, start, end -> onAddEvent(title, start, end); adding = false }
        )
    }
}

@Composable
private fun EventDialog(
    glass: GlassStyle,
    onDismiss: () -> Unit,
    onSave: (String, Int, Int) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var start by remember { mutableIntStateOf(19 * 60) }
    var end by remember { mutableIntStateOf(20 * 60) }

    val haptics = rememberHaptics()
    Dialog(onDismissRequest = onDismiss) {
        // 弹窗和详情 Sheet 用同一套玻璃与入场曲线（规范：选择类 = 弹窗）
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        AnimatedVisibility(
            visible = shown,
            enter = fadeIn(tween(GlassMotionSpec.FADE_MS)) +
                scaleIn(GlassMotion.base(), initialScale = 0.92f)
        ) {
        GlassPanel(Modifier.fillMaxWidth(), glass.copy(cornerRadiusPx = 72f)) {
        Column(Modifier.padding(20.dp)) {
            Text("添加日程", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                title, { title = it }, label = { Text("标题") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(WeekMath.formatMinute(start), style = MaterialTheme.typography.labelMedium)
                Box(Modifier.pressable { haptics.tick(); start = (start - 30).coerceAtLeast(0) }.padding(6.dp)) { Text("−") }
                Box(Modifier.pressable { haptics.tick(); start = (start + 30).coerceAtMost(23 * 60) }.padding(6.dp)) { Text("+") }
                Spacer(Modifier.width(10.dp))
                Text(WeekMath.formatMinute(end), style = MaterialTheme.typography.labelMedium)
                Box(Modifier.pressable { haptics.tick(); end = (end - 30).coerceAtLeast(start) }.padding(6.dp)) { Text("−") }
                Box(Modifier.pressable { haptics.tick(); end = (end + 30).coerceAtMost(24 * 60) }.padding(6.dp)) { Text("+") }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .pressable { haptics.tick(); onDismiss() },
                    contentAlignment = Alignment.Center
                ) { Text("取消", style = MaterialTheme.typography.labelLarge) }
                Box(
                    Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.62f),
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)
                            )
                        )
                    )
                        .pressable { haptics.tick(); onSave(title, start, end) },
                    contentAlignment = Alignment.Center
                ) { Text("保存", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary) }
            }
        }
        }
        }
    }
}

@Composable
private fun NextCard(o: Occurrence, nowMinute: Int, glass: GlassStyle, onClick: () -> Unit) {
    val ongoing = nowMinute >= o.startMinute
    val container = if (o.colorArgb != 0) {
        Color(o.colorArgb)
    } else {
        courseColor(o.category, o.name)
    }
    GlassPanel(
        Modifier.fillMaxWidth().pressable(onClick),
        glass.copy(cornerRadiusPx = 78f)
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(
                text = if (ongoing) "正在进行" else "下一节",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = o.name,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${WeekMath.formatMinute(o.startMinute)} – ${WeekMath.formatMinute(o.endMinute)}" +
                    (if (o.room.isNotBlank()) " · ${o.room}" else "") +
                    (if (o.teacher.isNotBlank()) " · ${o.teacher}" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(container.copy(alpha = 0.6f))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (ongoing) "还剩 ${o.endMinute - nowMinute} 分钟"
                        else "距上课 ${o.startMinute - nowMinute} 分钟",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(categoryAccent(o.category).copy(alpha = 0.22f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "第 ${o.startSection}-${o.endSection} 节",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun DayRow(o: Occurrence, nowMinute: Int, glass: GlassStyle, onClick: () -> Unit) {
    val active = nowMinute in o.startMinute until o.endMinute
    GlassPanel(
        Modifier.fillMaxWidth().pressable(onClick),
        glass.copy(cornerRadiusPx = 60f)
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(52.dp)) {
                Text(
                    text = WeekMath.formatMinute(o.startMinute),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = WeekMath.formatMinute(o.endMinute),
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(
                Modifier
                    .padding(horizontal = 8.dp)
                    .width(3.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(categoryAccent(o.category))
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = o.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = listOfNotNull(
                        o.room.takeIf { it.isNotBlank() },
                        o.teacher.takeIf { it.isNotBlank() }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (active) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.62f),
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)
                            )
                        )
                    )
                )
            }
        }
    }
}
