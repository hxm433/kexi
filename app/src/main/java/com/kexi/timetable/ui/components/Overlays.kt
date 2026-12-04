package com.kexi.timetable.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import com.kexi.timetable.ui.glass.BackdropLayer
import com.kexi.timetable.ui.glass.GlassBreakpoint
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.GlassZ
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.icons.KexiIcons

/*
 * 底部浮层：提示条 / 识别遮罩 / 底部停靠区（药丸 + 导航）。
 *
 * 这些都不属于任何一页，挂在根容器上，所以单独一个文件。
 */

/**
 * 底部停靠区：**添加药丸和导航放在同一个 Column 里**。
 *
 * 之前是各自 `align(BottomEnd)` / `align(BottomCenter)` 绝对定位，
 * 药丸 bottom=96dp、导航高 62dp + 12dp 边距 + 手势条 inset ≈ 98dp —— 必然重叠。
 * 现在按规范：导航距底 18dp、距左右 16dp，药丸压在导航上方 12dp，由布局保证不撞。
 */
@Composable
fun BottomDock(
    selected: Int,
    glass: GlassStyle,
    onSelect: (Int) -> Unit,
    onAdd: () -> Unit,
    showAdd: Boolean,
    modifier: Modifier = Modifier,
    contentBackdrop: BackdropLayer? = null,
    onDragProgress: ((Float) -> Unit)? = null,
    /** 实测高度（含手势条 inset 与 18dp 底部留白），供内容区避让 */
    onHeightMeasured: (Int) -> Unit = {}
) {
    // 只在 ≥600dp 时居中并限宽；手机档的布局和 padding 与改造前逐像素一致。
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .zIndex(GlassZ.NAV)
            .onSizeChanged { onHeightMeasured(it.height) }
    ) {
        val wide = maxWidth >= GlassBreakpoint.PHONE_MAX
        Column(
            modifier = Modifier
                .then(if (wide) Modifier.widthIn(max = GlassBreakpoint.NAV_MAX_WIDTH) else Modifier)
                .fillMaxWidth()
                .align(if (wide) Alignment.Center else Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 18.dp),
            horizontalAlignment = if (wide) Alignment.CenterHorizontally else Alignment.End
        ) {
            AnimatedVisibility(
                visible = showAdd,
                enter = fadeIn(tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard)) +
                    slideInVertically(tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard)) { it / 2 },
                exit = fadeOut(tween(GlassMotion.COLOR_MS)) +
                    slideOutVertically(tween(GlassMotion.COLOR_MS)) { it / 2 }
            ) {
                AddCoursePill(onClick = onAdd)
            }
            Spacer(Modifier.height(12.dp))
            GlassBottomBar(
                items = listOf(
                    KexiIcons.Today to "今天",
                    KexiIcons.CalendarMonth to "周视图"
                ),
                selected = selected,
                glass = glass,
                onSelect = onSelect,
                contentBackdrop = contentBackdrop,
                onDragProgress = onDragProgress
            )
        }
    }
}

/** 悬浮「添加课程」药丸。 */
@Composable
fun AddCoursePill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.62f),
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)
                            )
                        )
                    )
            .semantics {
                role = Role.Button
                contentDescription = "添加课程"
            }
            .pressable(onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = KexiIcons.Add,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "添加课程",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimary
        )
    }
}

/** 一条会自动消失的提示：淡入 + 轻微上移，2.2s 后淡出。 */
@Composable
fun ToastHost(
    message: String?,
    liftBottom: Dp,
    onTimeout: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(tween(GlassMotion.COLOR_MS)) +
            slideInVertically(tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard)) { it / 3 },
        exit = fadeOut(tween(GlassMotion.COLOR_MS)) +
            slideOutVertically(tween(GlassMotion.COLOR_MS)) { it / 3 },
        modifier = modifier.padding(bottom = liftBottom, start = 24.dp, end = 24.dp)
    ) {
        Box(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.inverseSurface)
                .padding(horizontal = 18.dp, vertical = 11.dp)
        ) {
            Text(
                text = message.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.inverseOnSurface
            )
        }
    }
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        delay(2200)
        onTimeout()
    }
}

/**
 * OCR / PDF 识别中：盖一层，避免以为没反应。
 *
 * [glass] 必须由调用方传入 —— 原来这里写的是 `GlassStyle(cornerRadiusPx = 72f)`，
 * 一个**默认构造**的玻璃参数：用户在设置里关掉液态玻璃、或把折射/可读性全关，
 * 这个遮罩依然按「全开」渲染，是全项目唯一一处不跟随设置的玻璃面板。
 */
@Composable
fun ImportingOverlay(glass: GlassStyle, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize().background(Color(0xAA000000)),
        contentAlignment = Alignment.Center
    ) {
        GlassPanel(Modifier, glass.copy(cornerRadiusPx = 72f)) {
            Column(
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    "正在识别…",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
