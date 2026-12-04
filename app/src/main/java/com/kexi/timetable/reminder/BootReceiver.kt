package com.kexi.timetable.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.kexi.timetable.KexiApp
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.core.log.DiagLog

/**
 * 开机后重建提醒链。
 *
 * 重启会清空 AlarmManager 里所有闹钟，**必须**重排，否则第二天起就再也没有提醒。
 * 同时若用户开了常驻后台，这里也要把前台服务拉起来 —— 开机是少数几个
 * 允许在后台启动前台服务的时机之一（BOOT_COMPLETED 属豁免场景）。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        // onReceive 只有约 10 秒，重排涉及多次查库 + 建 20 多个 PendingIntent，
        // 用 goAsync 延长生命周期，避免被系统在半途切断。
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // 开机广播可能早于 Application.onCreate 里的异步初始化完成，
                // 此时 container 尚未赋值（lateinit）。直接访问会抛
                // UninitializedPropertyAccessException 并中断整个提醒重排。
                val kexiApp = app as? KexiApp
                val ready = kexiApp != null && runCatching {
                    kexiApp.container
                }.isSuccess

                if (!ready) {
                    // 未就绪时只做提醒重排（ReminderScheduler 内部会再取 container，
                    // 那里同样有 catchingCancellable 兜底），跳过服务恢复，
                    // 因为服务恢复不影响「闹钟是否重排」这个主目标。
                    DiagLog.warn(TAG, "开机时 container 未就绪，跳过常驻服务恢复")
                    ReminderScheduler(app).rescheduleAll()
                    return@launch
                }

                ReminderScheduler(app).rescheduleAll()

                // 常驻服务的恢复：只在用户确实开启时才拉起。
                val enabled = catchingCancellable {
                    kexiApp.container.repo.settings.first().keepAliveEnabled
                }.getOrNull() == true
                if (enabled) {
                    KeepAliveSync.apply(app, true)
                }
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    companion object {
        private const val TAG = "kexi_boot"
    }
}
