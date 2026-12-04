package com.kexi.timetable.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.kexi.timetable.domain.time.WeekMath
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/*
 * 界面用的「当前时间」。
 *
 * 之前是 `remember { LocalDate.now() }` —— 永远停在首次组合那一刻：
 * 跨零点不换日期，倒计时也不会走。这里改成两个会自动推进的 state。
 */

/** 当前日期；到零点自动翻页。 */
@Composable
fun rememberToday(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = LocalDateTime.now()
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay()
            delay(Duration.between(now, nextMidnight).toMillis().coerceAtLeast(1_000) + 500)
            today = LocalDate.now()
        }
    }
    return today
}

/** 当前分钟数（0..1439）；每 30 秒推进一次，够「还剩 N 分钟」用。 */
@Composable
fun rememberNowMinute(): Int {
    var minute by remember { mutableIntStateOf(WeekMath.nowMinute()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            minute = WeekMath.nowMinute()
        }
    }
    return minute
}
