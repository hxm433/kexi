package com.kexi.timetable.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kexi.timetable.domain.time.WeekMask
import com.kexi.timetable.domain.time.band
import com.kexi.timetable.ui.components.LevelSegmented
import com.kexi.timetable.ui.components.Stepper
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics

/**
 * 单门课的颜色。
 *
 * 分类色只有 4 档，四门必修课全是同一个紫 —— 学生想给「高数」单独标红是刚需。
 * 0 表示「跟随分类」，其它值是用户自选。
 */
@Composable
internal fun CourseColorRow(current: Int, onPick: (Int) -> Unit) {
    val haptics = rememberHaptics()
    val presets = listOf(
        0 to "自动",
        0xFF7C6CF0.toInt() to "紫",
        0xFF4A90D9.toInt() to "蓝",
        0xFF2FA8A0.toInt() to "青",
        0xFF5FA86B.toInt() to "绿",
        0xFFE09A3C.toInt() to "橙",
        0xFFD96A8A.toInt() to "粉",
        0xFF7A8290.toInt() to "灰"
    )

    Column {
        Text(
            "颜色",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            presets.forEach { (argb, label) ->
                val selected = current == argb
                val fill = if (argb == 0) MaterialTheme.colorScheme.surfaceContainerHigh
                else Color(argb)
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(fill)
                        .then(
                            if (selected) {
                                Modifier.border(
                                    2.dp,
                                    MaterialTheme.colorScheme.onSurface,
                                    CircleShape
                                )
                            } else Modifier
                        )
                        .pressable { haptics.tick(); onPick(argb) },
                    contentAlignment = Alignment.Center
                ) {
                    if (argb == 0) {
                        Text("A", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/**
 * 时段周次选择：每周 / 单周 / 双周 + 起止周。
 *
 * `SlotDraft.weeks` 文本仍是唯一数据源：这里每次都按 `WeekMask.parse` 的结果回显，
 * 用户操作后只把「起-止(+单/双)」写回文本，保存链路照旧走 `WeekMask.parse`。
 * 解析不了或不是等步长区间的周次保持原文，模式三档全部未选中（不强行改写）。
 */
@Composable
internal fun WeekParityPicker(weeks: String, onChange: (String) -> Unit) {
    val mask = remember(weeks) { WeekMask.parse(weeks) }
    val band = remember(mask) { mask?.band() }
    // -1 = 不规则周次（未选中），0 = 每周，1 = 单周，2 = 双周
    val mode = when {
        band == null -> -1
        band.parity == 0 -> 0
        else -> band.parity
    }

    Column {
        LevelSegmented(listOf("每周", "单周", "双周"), mode, onSelect = { picked ->
            val start = when {
                band == null -> if (picked == 2) 2 else 1
                picked == 0 -> band.first
                else -> alignStep(band.first, band.first, picked)
            }
            val end = maxOf(band?.last ?: 16, start)
            onChange(weeksText(start, end, picked))
        })
        Spacer(Modifier.height(6.dp))
        if (band == null) {
            Text(
                "不规则周次保持原样，可在下方文本框直接修改",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stepper("起周", band.first) { v ->
                    val start = alignStep(v, band.first, mode)
                    onChange(weeksText(start, maxOf(band.last, start), mode))
                }
                Stepper("止周", band.last) { v ->
                    val end = alignStep(v, band.last, mode)
                    onChange(weeksText(minOf(band.first, end), end, mode))
                }
            }
        }
    }
}

/** 起止周对齐到所选单/双周：方向取自与当前值的比较，保证点一次 ± 一定移动一格。 */
private fun alignStep(value: Int, current: Int, parity: Int): Int {
    val v = value.coerceIn(1, 63)
    if (parity == 0) return v
    val matches = if (parity == 1) v % 2 == 1 else v % 2 == 0
    if (matches) return v
    return if (v > current) (v + 1).coerceAtMost(63) else (v - 1).coerceAtLeast(1)
}

private fun weeksText(start: Int, end: Int, parity: Int): String {
    val core = if (start == end) "$start" else "$start-$end"
    return when (parity) {
        1 -> "${core}单"
        2 -> "${core}双"
        else -> core
    }
}
