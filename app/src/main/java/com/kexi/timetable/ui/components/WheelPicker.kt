package com.kexi.timetable.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import com.kexi.timetable.ui.glass.rememberHaptics

/**
 * 单列滚轮：中间高亮、上下渐隐，滚动吸附（snap），停稳后回调选中项。
 *
 * 对齐用户给的参考样式：一屏 3 项（上/中/下），中间那项加粗放大。
 */
@Composable
fun WheelPicker(
    items: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    itemHeight: Dp = 40.dp,
    visibleCount: Int = 3
) {
    if (items.isEmpty()) return
    val haptics = rememberHaptics()
    // 注意：contentPadding 已经把首项推到视口中心，所以初始索引就是 selectedIndex 本身，
    // 不能再减 half（减了会整体偏一格，实测 08:55 显示成 07:50）。
    val state = rememberLazyListState(
        initialFirstVisibleItemIndex = selectedIndex.coerceIn(0, items.lastIndex)
    )
    val half = visibleCount / 2
    val padding = itemHeight * half

    // 中心项 = 距离视口中心最近的那一项
    val centered by remember {
        derivedStateOf {
            val info = state.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { abs((it.offset + it.size / 2) - center) }?.index ?: 0
        }
    }

    // 外部状态变化（如结束时间自动修正）时把滚轮同步过去，否则显示与结果不一致
    LaunchedEffect(selectedIndex) {
        val target = selectedIndex.coerceIn(0, items.lastIndex)
        if (!state.isScrollInProgress && state.firstVisibleItemIndex != target) {
            state.animateScrollToItem(target)
        }
    }
    // 停稳后回调。要先等布局完成（否则第一帧拿到的是错误中心值，会把初值改掉）
    val latestOnSelected by rememberUpdatedState(onSelected)
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        ready = true
    }
    LaunchedEffect(state, ready) {
        if (!ready) return@LaunchedEffect
        snapshotFlow { centered to state.isScrollInProgress }
            .collect { (idx, scrolling) ->
                if (!scrolling) latestOnSelected(idx)
            }
    }

    LazyColumn(
        state = state,
        modifier = modifier.height(itemHeight * visibleCount),
        contentPadding = PaddingValues(vertical = padding),
        flingBehavior = rememberSnapFlingBehavior(lazyListState = state),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        items(items.size) { i ->
            val distance = abs(i - centered)
            val scale = when (distance) {
                0 -> 1f
                1 -> 0.86f
                else -> 0.76f
            }
            val alpha = when (distance) {
                0 -> 1f
                1 -> 0.42f
                else -> 0.22f
            }
            Box(
                Modifier
                    .height(itemHeight)
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = items[i],
                    fontSize = if (distance == 0) 20.sp else 15.sp,
                    fontWeight = if (distance == 0) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/**
 * 中间那条选中带：画在滚轮下层，让"选中"这件事更明确。
 */
@Composable
fun WheelSelectionBand(itemHeight: Dp = 40.dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(itemHeight)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
    )
}

@Composable
fun WheelColumn(
    items: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    width: Dp,
    modifier: Modifier = Modifier
) {
    Box(modifier.width(width), contentAlignment = Alignment.Center) {
        WheelPicker(items, selectedIndex, onSelected)
    }
}
