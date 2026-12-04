package com.kexi.timetable.reminder

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kexi.timetable.MainActivity
import com.kexi.timetable.R
import com.kexi.timetable.core.log.DiagLog
import com.kexi.timetable.KexiApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking


/**
 * 常驻前台服务：让课表提醒在 App 未打开时也能稳定送达。
 *
 * ## 它到底解决什么问题
 *
 * 课前提醒的主路径是 `AlarmManager.setExactAndAllowWhileIdle` + `BroadcastReceiver`，
 * **不依赖进程存活**。所以这个服务不是提醒的必需品 —— 它解决的是另外三件事：
 *
 *  1. 部分国产 ROM（MIUI / EMUI / ColorOS）会冻结「非活跃应用」的闹钟投递，
 *     前台服务能把应用标成 active，显著降低被冻结的概率；
 *  2. 进程被清后排的下一个刷新闹钟会丢，
 *     常驻进程让这条链不会断；
 *  3 用户明确希望「应用一直在线」，这是可见、可控的实现方式。
 *
 * ## 为什么用 `foregroundServiceType="specialUse"`
 *
 * 课表提醒不属于 mediaPlayback / location / dataSync 任何一类。Android 14 起
 * 每个前台服务都必须声明类型，否则启动即抛 `MissingForegroundServiceTypeException`。
 * `specialUse` 是官方为「无法归入既有分类」的场景提供的类型，需要配
 * `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 说明用途（见 Manifest）。
 *
 * ## 启动失败的两种形态
 *
 *  - Android 12+ 在后台启动前台服务会抛 `ForegroundServiceStartNotAllowedException`；
 *  - 用户在系统里关掉了通知，前台服务通知不可见，系统同样会拒绝。
 *
 * 两种都只能 `runCatching` 兜住并降级为「不开服务」——提醒仍靠闹钟走，功能不残。
 */
class KeepAliveService : Service() {

    companion object {
        private const val TAG = "kexi_keepalive"

        /** 常驻通知的固定 id。固定值让重复启动时覆盖而不是堆叠。 */
        private const val NOTIFICATION_ID = 0x4B41

        /**
         * 尝试启动常驻服务。
         *
         * @return true = 已发起启动；false = 系统不允许（后台限制 / 通知被关）。
         *   返回 false 时调用方不应提示「已开启」，否则用户会以为生效了。
         */
        fun start(context: Context): Boolean {
            val intent = Intent(context, KeepAliveService::class.java)
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.onFailure {
                // Android 12+ 后台启动限制是预期内的失败，不该当成崩溃上报。
                DiagLog.warn(TAG, "常驻服务启动被系统拒绝（后台限制或通知已关）", it)
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, KeepAliveService::class.java)) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 必须**先**建通道再 startForeground，否则 Android 8+ 直接抛
        // `Bad notification for startForeground: invalid channel`。
        ReminderScheduler.ensureKeepAliveChannel(this)

        // ── 重建时必须复查用户意图 ──
        //
        // START_STICKY 的语义是「被系统杀掉后拉起」，但拉起时**不会**回头问用户还开不开。
        // 如果用户已在设置里关掉常驻，而服务是稍后被杀再重建的，
        // 系统会把它拉回来重新挂上通知 —— 用户看到「关了又自己亮了」。
        // 所以这里必须读一次设置：关着就立刻退出，并回 START_NOT_STICKY 停止复活循环。
        //
        // 这是 IO 读（DataStore），不能放主线程。用同步阻塞读的意义是：
        // 返回值必须在 onStartCommand 返回前确定，无法异步等。
        val wantKeepAlive = runCatching { readKeepAliveFlagBlocking() }.getOrDefault(false)
        if (!wantKeepAlive) {
            DiagLog.info(TAG, "设置已关闭常驻，服务退出且不再自动重建")
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        // 用 ServiceCompat：Android 14 要求显式传 type，旧版本会忽略该参数。
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                }
            )
        }.onFailure {
            DiagLog.error(TAG, "startForeground 失败，服务将自行停止", it)
        }.isSuccess

        if (!started) {
            // 起不来就干净退出。留在后台当普通服务既没意义，也会被系统很快杀掉。
            stopSelf()
            return START_NOT_STICKY
        }

        // START_STICKY：被系统杀掉后尝试重建。重建时 intent 为 null，
        // 但上面会先复查设置，用户已关闭时不会复活。
        return START_STICKY
    }

    /**
     * 同步读「常驻」开关。
     *
     * 为什么阻塞主线程：`onStartCommand` 必须在返回前给出 START_STICKY / NOT_STICKY，
     * 这个返回值决定系统要不要复活服务，无法异步决策。
     * DataStore 首次读取通常 <10ms（已有内存缓存），且这段只在服务启动时执行一次，
     * 不构成可感知的卡顿；比起「关了又自己亮」的错误行为，这个代价可以接受。
     */
    private fun readKeepAliveFlagBlocking(): Boolean =
        runBlocking(Dispatchers.IO) {
            (applicationContext as? KexiApp)
                ?.container?.repo?.settings?.first()?.keepAliveEnabled
                ?: false
        }

    /**
     * 常驻通知内容。
     *
     * 刻意做得**信息量很低**：它是「应用在后台」的状态指示，不是提醒本身。
     * 真正的课程提醒走另一条通道（IMPORTANCE_HIGH），两者互不干扰。
     */
    private fun buildNotification(): Notification {
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = android.app.PendingIntent.getActivity(
            this,
            0,
            open,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, ReminderScheduler.KEEPALIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("课隙正在后台运行")
            .setContentText("课表提醒会按时送达")
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()
    }

    override fun onDestroy() {
        // 用户主动关掉开关时不应该被「粘性重启」拉回来，所以这里不改返回值，
        // 而是让 stop() 走 stopService；若系统强杀，START_STICKY 会重建，
        // 重建后 onStartCommand 会重新读一次设置（见 App 启动处的同步逻辑）。
        super.onDestroy()
    }
}
