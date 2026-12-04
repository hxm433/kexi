package com.kexi.timetable.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.ui.SingleWheelSheet
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.ui.theme.contrastOn

/** 设置首页的六个分组。顺序即列表顺序。 */
enum class SettingsGroup(val title: String, val subtitle: String) {
    SEMESTER("学期", "学期管理 · 开学日期 · 周次校准"),
    PERSONALIZE("个性化", "液态玻璃 · 壁纸 · 效果"),
    TIME_DISPLAY("时间与显示", "课程时间 · 主题色 · 显示项"),
    REMINDER("提醒", "课前 · 下课预告 · 免打扰"),
    COURSES("课程管理", "全部课程 · 编辑 · 删除"),
    DATA("数据", "导出 · 备份 · 导入历史")
}

/** 圆形 − / + 按钮，和参考稿的节数增减一致。 */
@Composable
internal fun RoundCountButton(text: String, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.25f))
            .pressable { haptics.tick(); onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 18.sp, color = contrastOn(MaterialTheme.colorScheme.surfaceContainerHigh))
    }
}

/**
 * 「标签 + 值」可点击行，用于弹出选择器。
 *
 * 不直接用 `Stepper`：1–60 分钟、0–23 时这类区间靠 ± 逐个点太慢，
 * 滚轮一次就能到目标值。
 */
@Composable
internal fun QuietValueRow(
    label: String,
    value: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(if (enabled) Modifier.pressable { haptics.tick(); onClick() } else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            fontSize = 14.sp,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
        Spacer(Modifier.weight(1f))
        Text(
            value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
        Spacer(Modifier.width(4.dp))
        Text("›", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
    }
}

/**
 * 选「一天中的某一时刻」的滚轮。
 *
 * 步进 15 分钟：免打扰不需要分钟级精度，而 96 个选项滚起来太碎。
 * 15 分钟档位覆盖了「23:30 睡觉」「6:45 起床」这类常见需求。
 */
@Composable
internal fun QuietMinuteSheet(
    title: String,
    current: Int,
    glass: GlassStyle,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val step = 15
    val slots = (0 until 24 * 60 step step).toList()
    // 当前值不在 15 分钟档上时，取最近的档作为初始选中
    val idx = slots.indexOfFirst { it >= current }.let { if (it < 0) 0 else it }
    SingleWheelSheet(
        title = title,
        items = slots.map { WeekMath.formatMinute(it) },
        selectedIndex = idx,
        glass = glass,
        onDismiss = onDismiss,
        onConfirm = { i -> onConfirm(slots[i]) }
    )
}