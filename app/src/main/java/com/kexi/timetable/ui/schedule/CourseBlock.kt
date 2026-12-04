package com.kexi.timetable.ui.schedule

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.theme.courseColor
import com.kexi.timetable.domain.time.WeekDayNames

/**
 * 课表格子里的一块课。
 *
 * 手势是手写的 `awaitEachGesture`：`clickable` 和 `detectDragGesturesAfterLongPress`
 * 叠在一起会互相抢事件，实测长按完全没反应。
 *
 * 三个状态：
 *  - 500ms 内抬手 → 点击
 *  - 先超过 touchSlop → 让给外层滚动
 *  - 超时未动 → 进入拖动
 */
@Composable
fun CourseBlock(
    block: Block,
    day: Int,
    cellH: Dp,
    colWidthPx: Float,
    onClick: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onResize: (Int) -> Unit,
    onPreview: (HoverTarget?) -> Unit = {},
    sectionCount: Int = 15,

    showTeacher: Boolean = true,
    showRoom: Boolean = true,
    showWeeks: Boolean = true,
    cornerRadius: Dp = 16.dp,
    modifier: Modifier = Modifier,
    ghost: Boolean = false
) {
    // 用户给这门课单独选过色就用它，否则按分类
    val container = if (block.colorArgb != 0) {
        Color(block.colorArgb)
    } else {
        courseColor(block.category, block.name)
    }
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    // 深色主题下 courseColor 返回的仍是浅色（粉/淡紫），直接铺上去就是一片亮块，
    // 和深色的设置卡片完全对不上。这里把色相压暗，只保留可识别的色调。
    val tint = if (light) container else lerp(
        container, Color.Black, 0.62f
    )
    val alpha = when {
        ghost && light -> 0.55f
        ghost -> 0.30f
        else -> 1f
    }
    // 课程块也是玻璃：半透明，能透出格子和壁纸；不再是盖在格子上的实色贴纸
    val topAlpha = if (light) 0.62f else 0.55f
    val bottomAlpha = if (light) 0.44f else 0.38f
    val cellPx = with(LocalDensity.current) { cellH.toPx() }

    // 拖动阶段用普通 Float 跟手：手势 block 是 restricted suspension，里面调不了挂起函数
    var dragX by remember(block.courseId) { mutableFloatStateOf(0f) }
    var dragY by remember(block.courseId) { mutableFloatStateOf(0f) }
    var dragging by remember(block.courseId) { mutableStateOf(false) }
    var pressed by remember(block.courseId) { mutableStateOf(false) }
    // 规范「卡片按下 scale(0.975) + 200ms」——课程块也是一张卡片
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = tween(GlassMotion.PRESS_MS, easing = GlassMotion.Standard),
        label = "blockPress"
    )
    val offX = remember(block.courseId) { Animatable(0f) }
    val offY = remember(block.courseId) { Animatable(0f) }

    // 数据落地后立刻把偏移清零。
    // 整块移动时 start 变了、`key()` 会重建，这里用不上；
    // 但**按周拆分**时原块还留在原地（start 没变），不清零就会留一个错位的影子。
    LaunchedEffect(block.slotIds, block.start, block.end) {
        if (offX.value != 0f) offX.snapTo(0f)
        if (offY.value != 0f) offY.snapTo(0f)
    }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    // 略带回弹但不过冲：文档要求「慢而稳」
    val snap = spring<Float>(dampingRatio = 0.76f, stiffness = Spring.StiffnessMediumLow)

    // key 里必须带 block.start / block.end：否则拉伸之后 pointerInput 不会重启，
    // 手势里拿到的还是旧的 block（旧结束节次、旧 slotIds），表现为
    // 「预览框还是原来的长度」「移动静默失败后弹回」。
    // 灰块（不是本周的课）不给拖，但要能点 —— 点了跳到它真正上的那一周。
    // 原来这里是 `if (ghost) Modifier`，等于灰块完全没挂任何手势，onClick 永远不触发。
    val dragModifier = if (ghost) Modifier.pressable(onClick) else Modifier.pointerInput(
        block.courseId, block.start, block.end, day, colWidthPx, cellPx, sectionCount
    ) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            pressed = true

            val result = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull 0
                    if (!ch.pressed) return@withTimeoutOrNull 0
                    if (ch.positionChange().getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull 1
                }
                @Suppress("UNREACHABLE_CODE")
                2
            } ?: 2

            if (result == 0) {
                pressed = false
                onClick()
                return@awaitEachGesture
            }
            if (result == 1) {
                // 先滑动 → 让给外层滚动，不算按下
                pressed = false
                return@awaitEachGesture
            }

            dragX = 0f
            dragY = 0f
            dragging = true
            pressed = false
            if (GlassMotion.hapticsEnabled) {
                runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
            }

            var lastTarget: Pair<Int, Int>? = null
            while (true) {
                val ev = awaitPointerEvent()
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) break
                dragX += ch.positionChange().x
                dragY += ch.positionChange().y
                ch.consume()
                val t = snappedDelta(dragX, dragY, colWidthPx, cellPx)
                if (t != lastTarget) {
                    lastTarget = t
                    onPreview(previewOf(day, block, t.first, t.second, sectionCount))
                }
            }
            onPreview(null)
            pressed = false

            val dd = if (colWidthPx > 0f) (dragX / colWidthPx).roundToInt() else 0
            val ds = (dragY / cellPx).roundToInt()

            scope.launch {
                // 把手势期间的位移交给 Animatable，从当前位置起动画，避免跳一下
                offX.snapTo(dragX)
                offY.snapTo(dragY)
                dragging = false

                if (dd == 0 && ds == 0) {
                    launch { offX.animateTo(0f, snap) }
                    launch { offY.animateTo(0f, snap) }
                    return@launch
                }

                launch { offX.animateTo(dd * colWidthPx, snap) }
                launch { offY.animateTo(ds * cellPx, snap) }
                delay(260)
                onMove(dd, ds)
                // 被拒（冲突 / 越界）时数据不会变，等一会儿自己弹回去
                delay(420)
                if (offX.value != 0f || offY.value != 0f) {
                    launch { offX.animateTo(0f, snap) }
                    launch { offY.animateTo(0f, snap) }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer {
                translationX = if (dragging) dragX else offX.value
                translationY = if (dragging) dragY else offY.value
                val s = if (dragging) 1.05f else pressScale
                scaleX = s
                scaleY = s
                // 用户口径：液态玻璃与课块都不要阴影，拖动时只放大不投影
                shadowElevation = 0f
            }
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.verticalGradient(
                    listOf(tint.copy(alpha = topAlpha * alpha), tint.copy(alpha = bottomAlpha * alpha))
                )
            )
            .border(
                0.8.dp,
                if (light) MaterialTheme.colorScheme.onSurface.copy(alpha = if (ghost) 0.06f else 0.10f)
                else Color.White.copy(alpha = if (ghost) 0.08f else 0.18f),
                RoundedCornerShape(cornerRadius)
            )
            .then(dragModifier)
            // 读屏用户拿不到颜色和小字：把「什么课 · 周几 · 第几节 · 哪间教室」念出来
            .semantics {
                contentDescription = buildString {
                    append(block.name)
                    append("，周")
                    append(WeekDayNames.SINGLE.getOrNull(day - 1) ?: "")
                    append("，第 ${block.start}-${block.end} 节")
                    if (block.room.isNotBlank()) append("，${block.room}")
                    if (block.weeks.isNotBlank()) append("，${block.weeks} 周")
                }
            }
    ) {
        val tall = block.span >= 2
        Column(
            Modifier.padding(
                start = 5.dp,
                end = 1.dp,
                top = 4.dp,
                bottom = if (tall) 12.dp else 4.dp
            )
        ) {
            Text(
                text = block.name,
                fontSize = 10.sp,
                lineHeight = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (ghost) 0.45f else 1f),
                maxLines = if (tall) 3 else 2,
                overflow = TextOverflow.Ellipsis
            )
            if (tall && showRoom && block.room.isNotBlank()) {
                // 7 列布局下列宽只有 ~57dp，「@教三201」按 8sp 只能显示 4 个字就被截掉；
                // 块下半部本来就有大量空白，所以降到 7sp 并允许折两行
                Text(
                    text = "@${block.room}",
                    fontSize = 7.sp,
                    lineHeight = 8.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (ghost) 0.45f else 1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // 教师随周次换人时，第二行标出当前是谁上
            if (tall && showTeacher && block.teacher.isNotBlank() && block.teacher != block.name) {
                Text(
                    text = block.teacher,
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (ghost) 0.45f else 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (tall && showWeeks && block.weeks.isNotBlank()) {
                Text(
                    text = block.weeks,
                    fontSize = 7.sp,
                    lineHeight = 8.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (ghost) 0.35f else 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // 下边缘拉伸把手：向下拖 = 变长，向上拖 = 变短。
        //
        // **不能只在 `tall`（span >= 2）时提供**。原来这里是 `if (!ghost && tall)`，
        // 于是把一门课缩到 1 节之后手柄消失 —— 再也无法拉回来，只能删掉重建。
        // 1 节是边界状态，恰恰是最需要手柄的地方。
        //
        // 单节块高度只有 56–76dp，手柄若沿用固定 14dp 会占去 25%，还会和点击区域打架，
        // 所以高度按块高自适应（不超过 22%，最少 8dp）。
        if (!ghost) {
            val handleH = if (tall) 14.dp else (cellH * 0.22f).coerceAtLeast(8.dp)
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(handleH)
                    .pointerInput(block.courseId, block.start, block.end, day, cellPx, sectionCount) {
                        awaitEachGesture {
                            // 先吃掉 down，否则外层 verticalScroll 会把垂直拖动抢走
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            var acc = 0f
                            var lastEnd = block.end
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                acc += ch.positionChange().y
                                ch.consume()
                                // 跟手预览：虚线框立刻变成"松手后的长度"
                                val ne = (block.end + (acc / cellPx).roundToInt())
                                    .coerceIn(block.start, sectionCount)
                                if (ne != lastEnd) {
                                    lastEnd = ne
                                    onPreview(HoverTarget(day, block.start, ne))
                                }
                            }
                            onPreview(null)
                            val ne = (block.end + (acc / cellPx).roundToInt())
                                .coerceIn(block.start, sectionCount)
                            if (ne != block.end) onResize(ne)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .width(
                            if (tall) 22.dp else 18.dp      // 单节块窄一点，别糊满整格
                        )
                        .height(if (tall) 3.dp else 2.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = if (tall) 0.4f else 0.34f))
                )
            }
        }
    }
}

private fun previewOf(day: Int, block: Block, dayDelta: Int, secDelta: Int, sections: Int): HoverTarget {
    val nd = (day + dayDelta).coerceIn(1, 7)
    val start = (block.start + secDelta).coerceIn(1, sections)
    val end = (start + block.span - 1).coerceAtMost(sections)
    return HoverTarget(nd, start, end)
}
