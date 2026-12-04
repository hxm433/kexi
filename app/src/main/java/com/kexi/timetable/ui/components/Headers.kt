package com.kexi.timetable.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import com.kexi.timetable.ui.glass.AnimatedValueText
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.ui.icons.KexiIcons
import com.kexi.timetable.ui.theme.contrastOn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/**
 * 状态胶囊：悬浮在内容之上的玻璃胶囊，左侧一个带柔光的状态圆点。
 *
 * 规范（第五节）：这是 Flowmix 的标志组件，承担"我现在是什么状态"的即时告知。
 * 移植后内容换成学期进度：`第 2 周 · 周六 · 3 节课`。点它开周次选择。
 */
@Composable
fun StatusCapsule(
    text: String,
    glass: GlassStyle,
    dotColor: Color = MaterialTheme.colorScheme.primary,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val haptics = rememberHaptics()
    GlassPanel(
        modifier = modifier.height(32.dp),
        style = glass.copy(cornerRadiusPx = 32f)
    ) {
        Row(
            modifier = Modifier
                .height(32.dp)
                .then(if (onClick != null) Modifier.pressable { haptics.tick(); onClick() } else Modifier)
                .padding(start = 10.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            GlowDot(dotColor, 6.dp)
            // 切周 / 节数变化时文字滚一下，不是硬替换
            AnimatedValueText(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (onClick != null) {
                Icon(
                    imageVector = KexiIcons.ExpandMore,
                    contentDescription = "选择周次",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

/**
 * 周视图顶栏：`课程表  [第 2 周 ▾]  …… 回本周  ⚙`
 *
 * 胶囊只显示周次，日期不再占位：日期段会把右侧两个入口挤到贴边。
 */
@Composable
fun ScheduleHeader(
    title: String,
    capsule: String,
    week: Int,
    totalWeeks: Int,
    glass: GlassStyle,
    onWeek: (Int) -> Unit,
    onThisWeek: () -> Unit,
    onSettings: () -> Unit
) {
    var pickerOpen by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    // 胶囊在屏幕上的位置：下拉列表要贴在它正下方展开，才符合"点开一个下拉"的预期
    var capsuleBottom by remember { mutableStateOf(0.dp) }
    var capsuleLeft by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.width(10.dp))
        StatusCapsule(
            text = capsule,
            glass = glass,
            onClick = { pickerOpen = !pickerOpen },
            modifier = Modifier.onGloballyPositioned {
                val b = it.boundsInWindow()
                capsuleBottom = with(density) { b.bottom.toDp() }
                capsuleLeft = with(density) { b.left.toDp() }
            }
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = "回本周",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .pressable { haptics.tick(); onThisWeek() }
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )
        // 设置入口：图标 26dp、触控区 48dp（达标），
        // 并给一块浅圆底把它从壁纸上"抬"起来，不再是一个飘着的小灰点。
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.30f))
                .pressable(onSettings),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = KexiIcons.Settings,
                contentDescription = "设置",
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                modifier = Modifier.size(26.dp)
            )
        }
    }
    WeekDropdown(
        visible = pickerOpen,
        week = week,
        totalWeeks = totalWeeks,
        anchorTop = capsuleBottom,
        anchorLeft = capsuleLeft,
        onPick = { onWeek(it); pickerOpen = false },
        onDismiss = { pickerOpen = false }
    )
}

/** 今天页顶栏：`10 月 31 日  周六` + 状态胶囊 + 导入。 */
@Composable
fun TodayHeader(
    date: LocalDate,
    weekday: String,
    capsule: String,
    week: Int,
    totalWeeks: Int,
    glass: GlassStyle,
    onWeek: (Int) -> Unit,
    onImport: () -> Unit
) {
    var pickerOpen by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    var capsuleBottom by remember { mutableStateOf(0.dp) }
    var capsuleLeft by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 12.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${date.monthValue} 月 ${date.dayOfMonth} 日",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = weekday,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.62f),
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)
                            )
                        )
                    )
                    .pressable { haptics.tick(); onImport() }
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Text(
                    "导入课表",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        StatusCapsule(
            text = capsule,
            glass = glass,
            onClick = { pickerOpen = !pickerOpen },
            modifier = Modifier.onGloballyPositioned {
                val b = it.boundsInWindow()
                capsuleBottom = with(density) { b.bottom.toDp() }
                capsuleLeft = with(density) { b.left.toDp() }
            }
        )
    }
    WeekDropdown(
        visible = pickerOpen,
        week = week,
        totalWeeks = totalWeeks,
        anchorTop = capsuleBottom,
        anchorLeft = capsuleLeft,
        onPick = { onWeek(it); pickerOpen = false },
        onDismiss = { pickerOpen = false }
    )
}

/**
 * 周次下拉：点在胶囊上 → 紧贴胶囊下沿展开一列周次，再次点击胶囊收起。
 *
 * 原来是 `Dialog` 居中弹一个 5 列大网格。问题在于交互语义：
 * 胶囊右侧画着 `▾`（展开箭头），用户读到的是"点开会掉下一个列表"，
 * 结果屏幕正中砸出一块几乎占满宽度的方框 —— 箭头承诺的形态和实际形态不一致。
 *
 * 现在改成真正的下拉：
 * - 用 `Popup` 锚在胶囊下沿，宽度跟随胶囊，视觉上与胶囊连成一体；
 * - 单列纵向滚动，选中项加底色，点击即选并收起；
 * - 点外部 / 返回键收起，不做全屏遮罩。
 */
@Composable
private fun WeekDropdown(
    visible: Boolean,
    week: Int,
    totalWeeks: Int,
    anchorTop: Dp,
    anchorLeft: Dp,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    if (!visible) return
    val haptics = rememberHaptics()
    val count = totalWeeks.coerceAtLeast(1)
    val listState = rememberLazyListState(
        // 打开时直接滚到当前周附近，30 周也不会每次都从第 1 周开始翻
        initialFirstVisibleItemIndex = (week - 3).coerceIn(0, (count - 1).coerceAtLeast(0))
    )

    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(
            x = with(LocalDensity.current) { anchorLeft.roundToPx() },
            y = with(LocalDensity.current) { anchorTop.roundToPx() } + 6
        ),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        Column(
            Modifier
                .width(96.dp)
                .heightIn(max = 320.dp)
                // 用户口径：浮层也不要阴影
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(vertical = 6.dp)
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                items(count) { i ->
                    val w = i + 1
                    val active = w == week
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.90f)
                                else Color.Transparent
                            )
                            .pressable { haptics.tick(); onPick(w) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "第 $w 周",
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.onPrimary
                            else contrastOn(MaterialTheme.colorScheme.surfaceContainerHigh)
                        )
                        if (active) {
                            Text(
                                text = "✓",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}
