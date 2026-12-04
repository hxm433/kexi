package com.kexi.timetable.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kexi.timetable.ui.glass.BackdropLayer
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassMotionSpec
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.ui.theme.Playwrite
import com.kexi.timetable.ui.theme.contrastOn

/**
 * 底部导航：玻璃胶囊 + 白色指示块（M3 secondary indicator）。
 *
 * 规范：`padding 7px`、选中项是**实心白色圆角块**（不是换图标颜色），
 * 指示块**滑动**过去而不是瞬间换色。
 */
@Composable
fun GlassBottomBar(
    items: List<Pair<ImageVector, String>>,
    selected: Int,
    glass: GlassStyle,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** 内容层：给了就折射下面的课表（真液态玻璃），没给退回壁纸 */
    contentBackdrop: BackdropLayer? = null,
    /** 拖动进度：-1..1，用来联动主页面（拖动时内容跟着偏） */
    onDragProgress: ((Float) -> Unit)? = null
) {
    if (items.isEmpty()) return
    val light = MaterialTheme.colorScheme.surfaceContainer.luminance() > 0.5f
    // 深色主题下原来硬编码纯白：整条导航像开了手电，和「添加课程」的淡紫也不一致。
    // 统一用 primary / onPrimary，浅色是深靛蓝、深色是淡紫，两种主题都跟主题走。
    val indicator = MaterialTheme.colorScheme.primary
    val onIndicator = MaterialTheme.colorScheme.onPrimary
    val haptics = rememberHaptics()

    GlassPanel(
        modifier = modifier.fillMaxWidth().height(62.dp),
        style = glass.copy(cornerRadiusPx = 30f * 3),
        contentBackdrop = contentBackdrop
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(62.dp)) {
            val inset = 7.dp
            val slot = (maxWidth - inset * 2) / items.size
            // 跟手拖动：指示器随手指移动，松手吸附到最近一栏。
            // 之前只有点击切换 + 一段 tween，「不能拖动、没有交互感」。
            // 用 floatState + graphicsLayer：拖动时只重绘、不重组。
            // 之前 dragX 参与 offset 计算，每动一像素就整条 bar 重组一次，
            // draggable 被反复重建，手指一拖就断（「还是不能拖动」）。
            var dragX by remember { mutableFloatStateOf(0f) }
            var dragging by remember { mutableStateOf(false) }
            val restX = inset + slot * selected.coerceIn(0, items.lastIndex)
            val x by animateDpAsState(
                targetValue = restX,
                // 拖动中不要动画（要跟手），松手后才用弹簧吸附
                animationSpec = if (dragging) snap()
                else GlassMotion.spring<Dp>(damping = 0.8f),
                label = "navIndicator"
            )
            val density = LocalDensity.current
            val slotPx = with(density) { slot.toPx() }
            val restXPx = with(density) { restX.toPx() }

            // draggable 而不是 detectHorizontalDragGestures：
            // 后者拿不到「已被子按钮 clickable 消费的 down」，所以拖不动。
            // draggable 只在横向位移时消费事件，点击仍然能正常穿透到按钮。
            val dragState = rememberDraggableState { delta ->
                dragX = (dragX + delta).coerceIn(
                    -slotPx * selected,
                    slotPx * (items.lastIndex - selected)
                )
                onDragProgress?.invoke(if (slotPx > 0f) dragX / slotPx else 0f)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(62.dp)
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        onDragStarted = { dragging = true },
                        onDragStopped = {
                            val target = ((restXPx + dragX + slotPx / 2f) / slotPx)
                                .toInt().coerceIn(0, items.lastIndex)
                            dragX = 0f
                            dragging = false
                            onDragProgress?.invoke(0f)
                            if (target != selected) {
                                haptics.tick()
                                onSelect(target)
                            }
                        }
                    )
            ) {
                Box(
                    Modifier
                        // 用 lambda 重载：x 是动画状态，lambda 版在放置阶段才读取，
                        // 滑动动画期间不会因为「读状态」而触发重组（只重排）。
                        .offset { IntOffset(x.roundToPx(), inset.roundToPx()) }
                        // translationX 在绘制阶段读取：跟手但不触发重组
                        .graphicsLayer { translationX = dragX }
                        .width(slot)
                        .height(48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(indicator)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(62.dp).selectableGroup(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { i, (icon, label) ->
                    val active = i == selected
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(62.dp)
                            .semantics {
                                this.role = Role.Tab
                                this.selected = active
                                this.contentDescription = label
                            }
                            .clickableNoRipple { haptics.tick(); onSelect(i) },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 指示块滑动的同时，图标/文字颜色也渐变过去（规范：颜色过渡 220ms）
                        val tint by animateColorAsState(
                            targetValue = if (active) onIndicator else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = GlassMotion.base(),
                            label = "navTint"
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = if (active) 1.06f else 1f,
                            animationSpec = GlassMotion.fast(),
                            label = "navScale"
                        )
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(19.dp).graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                            }
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = tint,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** 无涟漪点击（玻璃上的按钮不要 M3 的水波纹）。 */
fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.then(
    Modifier.clickable(
        interactionSource = MutableInteractionSource(),
        indication = null,
        onClick = onClick
    )
)

/** 三档分段控件：Flowmix 的设置项全是有限枚举，不用滑块。 */
@Composable
fun LevelSegmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberHaptics()
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEachIndexed { i, label ->
            val active = i == selected
            // 选中态不是"瞬间换色"：底色与文字色都走 220ms，符合规范的颜色过渡
            val bg by animateColorAsState(
                // 选中块也走玻璃：实色 0.9 在暗背景上是一块塑料，降到 0.62 能透出底
                targetValue = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.62f) else Color.Transparent,
                animationSpec = GlassMotion.base(),
                label = "segBg"
            )
            val fg by animateColorAsState(
                targetValue = if (active) MaterialTheme.colorScheme.onPrimary else contrastOn(MaterialTheme.colorScheme.surfaceContainerHigh),
                animationSpec = GlassMotion.base(),
                label = "segFg"
            )
            val scale by animateFloatAsState(
                targetValue = if (active) 1f else 0.97f,
                animationSpec = GlassMotion.fast(),
                label = "segScale"
            )
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(RoundedCornerShape(11.dp))
                    .background(bg)
                    .pressable { haptics.tick(); onSelect(i) }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = fg
                )
            }
        }
    }
}

/** 空态：图标 + 一句话 + 一个主操作（Flowmix 规则：空态必须给动作）。 */
@Composable
fun EmptyState(
    title: String,
    subtitle: String,
    // modifier 必须是第一个可选参数（Compose API 约定）：
    // 调用方按位置传参时才不会把 Modifier 送到别的形参上。
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    // 空态也要"出现"而不是"啪一下摆上去"：淡入 + 上移 14dp
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val rise by animateFloatAsState(
        targetValue = if (shown) 0f else 14f,
        animationSpec = GlassMotion.base(),
        label = "emptyRise"
    )
    val alpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(GlassMotionSpec.FADE_MS),
        label = "emptyAlpha"
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = rise * 3f
                this.alpha = alpha
            }
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "空",
            fontFamily = Playwrite,
            fontSize = 44.sp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Box(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.62f),
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)
                            )
                        )
                    )
                    .pressable(onAction)
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(start = 4.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** 状态圆点：实心 + 一圈柔光，用在状态胶囊里。 */
@Composable
fun GlowDot(color: Color, size: Dp = 7.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size * 2), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(size * 2)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.16f))
        )
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(color)
        )
    }
}
