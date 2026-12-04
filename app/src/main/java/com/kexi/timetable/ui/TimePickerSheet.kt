package com.kexi.timetable.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import com.kexi.timetable.ui.components.WheelColumn
import com.kexi.timetable.ui.components.WheelSelectionBand
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.domain.time.WeekMath

/**
 * 时间段选择弹层：**左右两组滚轮**（开始 时:分 — 结束 时:分）。
 *
 * 这是用户点名要的交互（参考录屏）：点某一节课的时间 → 底部弹出双组滚轮，
 * 中间一条选中带，取消 / 确定。
 */
@Composable
fun TimeRangeSheet(
    title: String,
    startMinute: Int,
    endMinute: Int,
    glass: GlassStyle,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit
) {
    // 时间可以任意填：0 点到 23 点、分钟精确到 1 分钟。
    // 以前只有 6:00–23:00 且分钟按 5 分钟步进，学校作息再怪也填不进去。
    val hours = remember { (0..23).map { it.toString().padStart(2, '0') } }
    val minutes = remember { (0..59).map { it.toString().padStart(2, '0') } }

    var sh by remember { mutableIntStateOf((startMinute / 60).coerceIn(0, hours.lastIndex)) }
    var sm by remember { mutableIntStateOf((startMinute % 60).coerceIn(0, minutes.lastIndex)) }
    var eh by remember { mutableIntStateOf((endMinute / 60).coerceIn(0, hours.lastIndex)) }
    var em by remember { mutableIntStateOf((endMinute % 60).coerceIn(0, minutes.lastIndex)) }

    val density = LocalDensity.current
    val enter = remember { Animatable(700f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        enter.animateTo(0f, tween(GlassMotion.SHEET_MS, easing = GlassMotion.Emphasized))
    }
    BackHandler { onDismiss() }

    // 结束早于开始（**等于**都不算有效）→ 自动把结束滚到「开始 + 45 分钟」，
    // 而不是在底部提示里偷偷钳制（那样滚轮显示和实际结果会对不上）。
    // 只在这一种情况下动，其余时长（哪怕 5 分钟）都尊重用户填的值。
    LaunchedEffect(sh, sm) {
        val startAbs = sh * 60 + sm
        val endAbs = eh * 60 + em
        if (endAbs <= startAbs) {
            val target = (startAbs + 45).coerceAtMost(24 * 60 - 1)
            eh = target / 60
            em = target % 60
        }
    }

    fun closeThen(action: () -> Unit) {
        scope.launch {
            enter.animateTo(700f, tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard))
            action()
        }
    }

    // 用 Dialog 承载：系统负责遮罩层级和「点外部关闭」，
    // 手写 scrim 会盖在面板上抢走滚轮的拖动事件（实测点滚轮直接关掉）
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        GlassPanel(
            modifier = Modifier
                .fillMaxWidth()
                // lambda 重载：enter 是动画状态，放置阶段才读取
                .offset { IntOffset(0, enter.value.roundToInt()) },
            style = glass.copy(cornerRadiusPx = 84f)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                Spacer(Modifier.height(10.dp))

                // 选中带画在滚轮下层，横向贯穿四列
                Box(Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        WheelSelectionBand(itemHeight = 40.dp)
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WheelColumn(hours, sh, { sh = it }, width = 54.dp)
                        WheelColumn(minutes, sm, { sm = it }, width = 54.dp)
                        Text(
                            "—",
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                        WheelColumn(hours, eh, { eh = it }, width = 54.dp)
                        WheelColumn(minutes, em, { em = it }, width = 54.dp)
                    }
                }

                Spacer(Modifier.height(10.dp))
                val haptics = rememberHaptics()
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SheetButton(
                        text = "取消",
                        primary = false,
                        modifier = Modifier.weight(1f),
                        onClick = { haptics.tick(); closeThen(onDismiss) }
                    )
                    SheetButton(
                        text = "确定",
                        primary = true,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            haptics.tick()
                            val s = sh * 60 + sm
                            var e = eh * 60 + em
                            // 结束必须晚于开始；时长不设下限（短课、午间课都允许）
                            if (e <= s) e = (s + 45).coerceAtMost(24 * 60 - 1)
                            closeThen { onConfirm(s, e.coerceIn(0, 24 * 60)) }
                        }
                    )
                }
                Spacer(Modifier.height(4.dp))
                val shownEnd = if (eh * 60 + em <= sh * 60 + sm) {
                    ((sh * 60 + sm) + 45).coerceAtMost(24 * 60 - 1)
                } else eh * 60 + em
                Text(
                    text = "开始 ${WeekMath.formatMinute(sh * 60 + sm)} · " +
                        "结束 ${WeekMath.formatMinute(shownEnd)}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
        }
    }
}

@Composable
private fun SheetButton(
    text: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (primary) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f)
            )
            .pressable(onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * 单列滚轮弹层：用于「单节课程时长 / 课间休息时长」这种单值选择。
 */
@Composable
fun SingleWheelSheet(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    glass: GlassStyle,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var index by remember { mutableIntStateOf(selectedIndex.coerceIn(0, items.lastIndex)) }
    val density = LocalDensity.current
    val enter = remember { Animatable(700f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        enter.animateTo(0f, tween(GlassMotion.SHEET_MS, easing = GlassMotion.Emphasized))
    }
    BackHandler { onDismiss() }
    val haptics = rememberHaptics()

    fun closeThen(action: () -> Unit) {
        scope.launch {
            enter.animateTo(700f, tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard))
            action()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        GlassPanel(
            modifier = Modifier
                .fillMaxWidth()
                // lambda 重载：enter 是动画状态，放置阶段才读取
                .offset { IntOffset(0, enter.value.roundToInt()) },
            style = glass.copy(cornerRadiusPx = 84f)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    WheelSelectionBand(itemHeight = 40.dp)
                    WheelColumn(items, index, { index = it }, width = 96.dp)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SheetButton("取消", false, Modifier.weight(1f)) { haptics.tick(); closeThen(onDismiss) }
                    SheetButton("确定", true, Modifier.weight(1f)) {
                        haptics.tick()
                        closeThen { onConfirm(index) }
                    }
                }
            }
        }
        }
    }
}
