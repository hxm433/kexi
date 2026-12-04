package com.kexi.timetable.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kexi.timetable.data.prefs.Settings
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.reminder.ReminderScheduler
import com.kexi.timetable.ui.SingleWheelSheet
import com.kexi.timetable.ui.components.ActionChip
import com.kexi.timetable.ui.components.SettingsCard
import com.kexi.timetable.ui.components.SwitchRow
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.vm.AppState


@Composable
internal fun ReminderPage(state: AppState, actions: ReminderActions, s: Settings, glass: GlassStyle) {
    // 提前量：1–60 分钟自由选择（原来是 5/10/20 三档）
    var pickLead by remember { mutableStateOf(false) }
    // 免打扰：开始 / 结束两个时刻各自可选（原来是三档预设）
    var pickQuietStart by remember { mutableStateOf(false) }
    var pickQuietEnd by remember { mutableStateOf(false) }
    // 常驻开关失败时要区分「通知被关」和「后台启动被限制」，需要查实时权限状态
    val ctx = LocalContext.current

    SettingsCard(glass, title = "提醒", index = 0) {
        SwitchRow("上课提醒", s.reminderEnabled) { actions.setReminderEnabled(it) }

        // 点击整行弹出滚轮，而不是在行内塞一个 ± 步进器：
        // 1–60 共 60 个值，靠点 50 次才到 60 分钟没人受得了。
        QuietValueRow(
            label = "提前",
            value = "${s.reminderLead} 分钟",
            enabled = s.reminderEnabled
        ) { pickLead = true }

        SwitchRow("下课预告", s.endReminderEnabled) { actions.setEndReminder(it) }

        // ── 常驻后台 ──
        //
        // 说明必须写在开关旁边，而不是藏在二级页：这是用户唯一能判断
        // 「我为什么要为它常驻一条通知」的地方。默认关闭，因为常驻通知是可见打扰。
        SwitchRow("常驻后台", s.keepAliveEnabled) { on ->
            actions.setKeepAlive(on) { ok ->
                // 只在不成功时提示。成功就静默 —— 用户已经看到开关变过来了。
                //
                // 失败有两种原因，给出的下一步不同，不能一句「请开启通知」蒙过去：
                //  1. 通知被关 —— 前台服务的通知不可见，系统直接拒绝；
                //  2. Android 12+ 的后台启动限制 —— 用户刚从前台离开时也可能被拦。
                if (!ok) {
                    val noNotify = !ReminderScheduler.notificationsEnabled(ctx)
                    actions.toast(
                        if (noNotify) "无法常驻：请先在系统设置里允许课隙发送通知"
                        else "无法常驻：系统限制了后台启动，请把课隙切到前台后再试"
                    )
                }
            }
        }
        Text(
            if (s.keepAliveEnabled) {
                "已常驻：通知栏会保留一条静音状态条。部分国产系统需同时允许「自启动」。"
            } else {
                "关闭时仍会收到提醒（走系统闹钟）。开启可降低后台被冻结导致漏提醒的概率。"
            },
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp, top = 2.dp, bottom = 6.dp)
        )
    }

    SettingsCard(glass, title = "免打扰", index = 1) {
        val quietOn = s.quietStart != s.quietEnd
        SwitchRow("启用免打扰", quietOn) { on ->
            if (on) {
                // 开启时给一个常见默认（23:00–07:00）；关掉时置为相等表示「未启用」
                actions.setQuietHours(23 * 60, 7 * 60)
            } else {
                actions.setQuietHours(0, 0)
            }
        }
        QuietValueRow(
            label = "从",
            value = if (quietOn) WeekMath.formatMinute(s.quietStart) else "—",
            enabled = quietOn
        ) { pickQuietStart = true }
        QuietValueRow(
            label = "到",
            value = if (quietOn) WeekMath.formatMinute(s.quietEnd) else "—",
            enabled = quietOn
        ) { pickQuietEnd = true }

        Spacer(Modifier.height(6.dp))
        Text(
            if (quietOn) {
                // 说明跨零点行为，否则用户看到「23:00 → 07:00」会怀疑是不是写反了
                val crossMidnight = s.quietStart > s.quietEnd
                "时段内不推送课前提醒和摘要，免得半夜被吵。" +
                    (if (crossMidnight) "（跨零点：从 ${WeekMath.formatMinute(s.quietStart)} 到次日 ${WeekMath.formatMinute(s.quietEnd)}）" else "") +
                    "每晚 21:00 还会推一条次日课程摘要。"
            } else {
                "未启用：任何时间都会提醒。每晚 21:00 仍会推一条次日课程摘要。"
            },
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    // ── 弹层 ──
    if (pickLead) {
        // 1..60 分钟，索引 = 分钟 - 1
        val items = (Settings.MIN_REMINDER_LEAD..Settings.MAX_REMINDER_LEAD).map { "$it 分钟" }
        SingleWheelSheet(
            title = "提前多久提醒",
            items = items,
            selectedIndex = (s.reminderLead - Settings.MIN_REMINDER_LEAD)
                .coerceIn(0, items.lastIndex),
            glass = glass,
            onDismiss = { pickLead = false },
            onConfirm = { i ->
                pickLead = false
                actions.setReminderLead(Settings.MIN_REMINDER_LEAD + i)
            }
        )
    }
    if (pickQuietStart) {
        QuietMinuteSheet(
            title = "免打扰开始时间",
            current = s.quietStart,
            glass = glass,
            onDismiss = { pickQuietStart = false },
            onConfirm = { m ->
                pickQuietStart = false
                // 选成与结束时间相同会导致「关闭」，这里挪开一分钟保持生效
                val end = if (m == s.quietEnd) (m + 60) % (24 * 60) else s.quietEnd
                actions.setQuietHours(m, end)
            }
        )
    }
    if (pickQuietEnd) {
        QuietMinuteSheet(
            title = "免打扰结束时间",
            current = s.quietEnd,
            glass = glass,
            onDismiss = { pickQuietEnd = false },
            onConfirm = { m ->
                pickQuietEnd = false
                val start = if (m == s.quietStart) (m + 60) % (24 * 60) else s.quietStart
                actions.setQuietHours(start, m)
            }
        )
    }

    // 提醒能不能准时到，取决于两个系统开关 —— 这里给出状态和直达入口
    SettingsCard(glass, title = "可靠性", index = 2) {
        val ctx = LocalContext.current
        // 权限可能在系统设置里开启，返回本页（ON_RESUME）时必须重查，
        // 否则 remember{} 只算一次，界面永远停在"未开启"。
        var canExact by remember { mutableStateOf(ReminderScheduler.canScheduleExact(ctx)) }
        // 通知总开关同理：用户可能先拒了权限、后来在系统设置里放开。
        var canNotify by remember { mutableStateOf(ReminderScheduler.notificationsEnabled(ctx)) }
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val observer = object : LifecycleEventObserver {
                override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                    if (event == Lifecycle.Event.ON_RESUME) {
                        canExact = ReminderScheduler.canScheduleExact(ctx)
                        canNotify = ReminderScheduler.notificationsEnabled(ctx)
                    }
                }
            }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }

        // 通知权限是「提醒能不能响」的总闸。
        //
        // 之前只在首次拒绝时弹一次 Toast，此后每次启动静默 launch()，
        // 系统多半直接返回 denied —— 用户再也不知道提醒其实不会响。
        // 放在可靠性卡片最上面：它是比「精确/不精确」更前置的失败原因。
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (canNotify) "通知已开启" else "通知未开启",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    if (canNotify) "课前提醒可以正常弹出"
                    else "提醒会被系统直接丢弃，且不会有任何提示",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!canNotify) {
                ActionChip("去开启") {
                    runCatching {
                        ctx.startActivity(
                            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (canExact) "精确提醒已开启" else "精确提醒未开启",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    if (canExact) "课前提醒会准点弹出"
                    else "系统限制下会晚几分钟到十几分钟，建议开启",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!canExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ActionChip("去开启") {
                    runCatching {
                        ctx.startActivity(
                            Intent(
                                android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:${ctx.packageName}")
                            )
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("后台白名单", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "小米 / 华为 / OPPO 需要允许「自启动」和「后台运行」，否则提醒会被系统杀掉",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ActionChip("去设置") {
                runCatching {
                    ctx.startActivity(
                        Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    )
                }
            }
        }
    }
}