package com.kexi.timetable.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.ui.glass.AnimatedValueText
import com.kexi.timetable.ui.glass.EntranceItem
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.ui.icons.KexiIcons
import com.kexi.timetable.ui.theme.contrastOn

/*
 * 设置页的通用控件。
 *
 * 二级页现在是**盖在壁纸上的全屏 Sheet**，所以卡片统一走 GlassPanel，
 * 和主页面同一套材质 —— 之前设置页用实底 surface + surfaceContainer 卡片，
 * 和外面的玻璃完全两套观感，这就是"二级页面和表面风格不统一"。
 */

@Composable
fun SettingsTopBar(title: String, subtitle: String? = null, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .clip(CircleShape)
                .pressable(onBack)
                .padding(10.dp)
        ) {
            Icon(
                imageVector = KexiIcons.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(2.dp))
        // 标题和副标题必须一起过渡：分开做会出现「设置」配「个性化」副标题的错帧
        AnimatedContent(
            targetState = title to subtitle,
            transitionSpec = {
                (fadeIn(tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard)) +
                    slideInVertically(tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard)) { it / 3 })
                    .togetherWith(fadeOut(tween(GlassMotion.COLOR_MS)))
            },
            label = "settingsTitle"
        ) { (t, sub) ->
            Column {
                Text(
                    text = t,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (sub != null) {
                    Text(
                        text = sub,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** 设置首页的一行：玻璃卡片 + 标题 / 副标题 / 右箭头。 */
@Composable
fun SettingsRow(
    title: String,
    subtitle: String,
    glass: GlassStyle,
    onClick: () -> Unit
) {
    val haptics = rememberHaptics()
    GlassPanel(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp),
        style = glass.copy(cornerRadiusPx = 60f)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressable(onClick)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(3.dp))
                Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(
                imageVector = KexiIcons.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** 设置子页里的分组卡片（玻璃）。 */
@Composable
fun SettingsCard(
    glass: GlassStyle,
    title: String? = null,
    index: Int = 0,
    content: @Composable ColumnScope.() -> Unit
) {
    // 卡片按 45ms 递进入场，和首页六行同一套节奏
    EntranceItem(index) {
    GlassPanel(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        style = glass.copy(cornerRadiusPx = 52f)
    ) {
        Column(Modifier.padding(16.dp)) {
            if (title != null) {
                Text(
                    title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
            }
            content()
        }
    }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            // 整行可点，命中区域比开关本身大得多（开关只有 52×32）
            .pressable { haptics.tick(); onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (checked) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        // 开关自己已有 200ms 的滑块动画，这里不要再套一层，否则会双重缓动。
        // enabled=false：点击由整行的 pressable 统一处理，避免 Switch 与父行各触发一次 onChange。
        // 但 disabled 默认配色会把「开」画成灰轨道 + 12% 透明滑块，浅色玻璃下与「关」
        // 几乎无法区分（实测缺陷）。所以显式把 disabled 配色给回主题色，状态才读得出来。
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = false,
            colors = SwitchDefaults.colors(
                disabledCheckedTrackColor = MaterialTheme.colorScheme.primary,
                disabledCheckedThumbColor = MaterialTheme.colorScheme.onPrimary,
                disabledUncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                disabledUncheckedThumbColor = MaterialTheme.colorScheme.outline,
                disabledUncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                disabledCheckedBorderColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@Composable
fun SegmentRow(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        LevelSegmented(options, selected.coerceIn(0, options.lastIndex), onSelect)
    }
}

/** −/+ 步进器：设置里全是小整数，不用滑块。 */
@Composable
fun Stepper(label: String, value: Int, display: String? = null, onChange: (Int) -> Unit) {
    val haptics = rememberHaptics()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f))
                .pressable { haptics.tick(); onChange(value - 1) },
            contentAlignment = Alignment.Center
        ) { Text("−", color = contrastOn(MaterialTheme.colorScheme.surfaceContainerHigh)) }
        // 数值不是"跳"过去，而是纵向滚一下
        AnimatedValueText(
            text = display ?: "$value",
            modifier = Modifier.width(if (display != null) 52.dp else 32.dp),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f))
                .pressable { haptics.tick(); onChange(value + 1) },
            contentAlignment = Alignment.Center
        ) { Text("+", color = contrastOn(MaterialTheme.colorScheme.surfaceContainerHigh)) }
    }
}

@Composable
fun ActionChip(label: String, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f))
            .pressable { haptics.tick(); onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = contrastOn(MaterialTheme.colorScheme.surfaceContainerHigh))
    }
}

/** 卡片之间的细分隔线。 */
@Composable
fun RowDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
        thickness = 1.dp,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}

/**
 * 设置里「标签 …… 值 ›」的一行。
 *
 * 原来有两个函数：[SlotTimeRow]（节次时间行）和 [TimeSettingRow]（单节/课间时长行），
 * 二者除了「值怎么拼」以外**逐行相同** —— 同一个 Row、同一个 clip + pressable、
 * 同一个 weight(1f) 的标签、同一个旋转 -90° 的箭头。参数化成一个 value 字符串后合并，
 * 少一处将来要同步修改的重复代码。
 *
 * @param value 右侧的值（调用方自己拼好，比如 `09:50 - 10:35` 或 `45 分钟`）
 */
@Composable
fun SettingValueRow(label: String, value: String, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .pressable { haptics.tick(); onClick() }
            .padding(horizontal = 6.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        Text(
            text = value,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Icon(
            imageVector = KexiIcons.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.padding(start = 6.dp).size(16.dp).graphicsLayer { rotationZ = -90f }
        )
    }
}

/** 一节课的时间行：`第 3 节课        09:50 – 10:35   ›`（点整行开双组滚轮）。 */
@Composable
fun SlotTimeRow(label: String, startMinute: Int, endMinute: Int, onClick: () -> Unit) {
    SettingValueRow(
        label = label,
        value = WeekMath.formatMinute(startMinute) + " - " + WeekMath.formatMinute(endMinute),
        onClick = onClick
    )
}

/** 单节时长 / 课间时长这类「标签 + 文本值」行。 */
@Composable
fun TimeSettingRow(label: String, value: String, onClick: () -> Unit) {
    SettingValueRow(label = label, value = value, onClick = onClick)
}


