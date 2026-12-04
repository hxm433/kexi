package com.kexi.timetable.reminder

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.kexi.timetable.core.log.DiagLog

/**
 * 依据设置同步服务的启停状态。
 *
 * 单独抽出来是因为有四个触发点：App 启动、开机、设置开关、通知权限变更。
 * 每处都自己判断一遍容易漏，集中在这里只需保证「读设置 → 对照实际状态 → 动作」一次。
 */
object KeepAliveSync {

    suspend fun apply(context: Context, enabled: Boolean): Boolean {
        val ctx = context.applicationContext
        if (!enabled) {
            KeepAliveService.stop(ctx)
            return false
        }
        // 没有通知权限时前台服务通知不可见，系统会拒绝启动 —— 提前返回，
        // 避免一次注定失败的 startForegroundService。
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) {
            DiagLog.warn("kexi_keepalive", "通知未开启，跳过启动常驻服务")
            return false
        }
        return KeepAliveService.start(ctx)
    }
}