package com.kexi.timetable.reminder

import com.kexi.timetable.core.log.DiagLog
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.util.Log
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.workDataOf

import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.domain.schedule.OccurrenceBuilder
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.KexiApp
import com.kexi.timetable.MainActivity
import com.kexi.timetable.R

private const val TAG = "kexi_reminder"
private const val CHANNEL_ID = "course_reminder"
private const val SUMMARY_WORK = "kexi_daily_summary"

class ReminderScheduler(private val context: Context) {

    fun rescheduleAll() {
        val app = context.applicationContext as? KexiApp ?: return
        val repo = app.container.repo

        scope.launch {
            // 这里必须留失败日志。整段是 catchingCancellable，异常不会冒泡到任何地方 ——
            // 提醒排不上时用户完全无感知、开发者也无迹可查（R3 登记为 I-COR-006）。
            catchingCancellable {
                // WorkManager.getInstance 会打开 workdb（实测 3s+），
                // 原来在调用方线程上跑，压在冷启动路径上直接 ANR，现在放进 IO 协程里
                val wm = WorkManager.getInstance(context)
                wm.cancelAllWorkByTag(TAG)
                val settings = repo.settings.first()
                // 注意：这里的 return@launch 会跳过**剩余全部排程**（含每日汇总），
                // 这是刻意的 —— 没有学期/课表就没有可排的课。但要用日志把
                // 「正常无学期」和「查询失败」区分开，否则两者在日志里长得一模一样（I-COR-007）。
                val semester = repo.currentSemester()
                if (semester == null) {
                    Log.i(TAG, "跳过排程：当前没有学期")
                    return@launch
                }
                val timetable = repo.currentTimetable(semester.id)
                if (timetable == null) {
                    Log.i(TAG, "跳过排程：学期 ${semester.id} 下没有课表")
                    return@launch
                }
                val scheme = repo.schemeFor(timetable)
                val courses = repo.coursesOf(timetable.id)
                val exceptions = repo.exceptionsOf(timetable.id)

                if (settings.reminderEnabled) {
                    val now = LocalDateTime.now()
                    // 排未来一周：原实现只排今明两天，周末/假期后隔天不开 App 就整天没提醒
                    for (offset in 0L..7L) {
                        val date = LocalDate.now().plusDays(offset)
                        val occ = OccurrenceBuilder.buildForDate(date, semester, courses, exceptions, scheme)
                        for (o in occ) {
                            val lead = settings.reminderLead
                            val start = date.atTime(minutesToTime(o.startMinute)).minusMinutes(lead.toLong())
                            if (start.isBefore(now)) continue
                            val delay = Duration.between(now, start).toMinutes().coerceAtLeast(0)
                            val title = "还有 $lead 分钟上 ${o.name}"
                            // 通知正文：时间 + 教室 + 教师。用户锁屏看到这三项就知道该不该起身。
                            val body = buildString {
                                append(WeekMath.formatMinute(o.startMinute))
                                append("–").append(WeekMath.formatMinute(o.endMinute))
                                if (o.room.isNotBlank()) append(" · ").append(o.room)
                                if (o.teacher.isNotBlank()) append(" · ").append(o.teacher)
                            }
                            // 卡点场景优先精确闹钟；没有权限再退回 WorkManager
                            if (!scheduleExact(
                                    title, body, start,
                                    settings.quietStart, settings.quietEnd,
                                    courseId = o.courseId, dayOfWeek = o.dayOfWeek
                                )
                            ) {
                                wm.enqueue(
                                    OneTimeWorkRequestBuilder<ReminderWorker>()
                                        .setInitialDelay(delay, TimeUnit.MINUTES)
                                        .setInputData(workDataOf(
                                            "title" to title, "text" to body,
                                            "id" to (title + start.toString()).hashCode(),
                                            "courseId" to o.courseId,
                                            "dayOfWeek" to o.dayOfWeek
                                        ))
                                        .addTag(TAG)
                                        .build()
                                )
                            }

                            // 下课预告：到点推一条，免得拖堂时忘了下一节
                            if (settings.endReminderEnabled) {
                                val endAt = date.atTime(minutesToTime(o.endMinute))
                                if (endAt.isAfter(now)) {
                                    val endDelay = Duration.between(now, endAt).toMinutes().coerceAtLeast(0)
                                    val t = "下课了 · ${o.name}"
                                    val b = buildString {
                                        append(WeekMath.formatMinute(o.endMinute)).append(" 结束")
                                        if (o.room.isNotBlank()) append(" · ").append(o.room)
                                    }
                                    if (!scheduleExact(
                                            t, b, endAt,
                                            settings.quietStart, settings.quietEnd,
                                            courseId = o.courseId, dayOfWeek = o.dayOfWeek
                                        )
                                    ) {
                                        wm.enqueue(
                                            OneTimeWorkRequestBuilder<ReminderWorker>()
                                                .setInitialDelay(endDelay, TimeUnit.MINUTES)
                                                .setInputData(workDataOf(
                                                    "title" to t, "text" to b,
                                                    "id" to (t + endAt.toString()).hashCode(),
                                                    "courseId" to o.courseId,
                                                    "dayOfWeek" to o.dayOfWeek
                                                ))
                                                .addTag(TAG)
                                                .build()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 每晚 21:00 推次日摘要
                val target = LocalDate.now().atTime(LocalTime.of(21, 0))
                val at = if (target.isAfter(LocalDateTime.now())) target else target.plusDays(1)
                val delay = Duration.between(LocalDateTime.now(), at).toMinutes().coerceAtLeast(1)
                val periodic = PeriodicWorkRequestBuilder<DailySummaryWorker>(24, TimeUnit.HOURS)
                    .setInitialDelay(delay, TimeUnit.MINUTES)
                    .addTag(TAG)
                    .build()
                wm.enqueueUniquePeriodicWork(SUMMARY_WORK, ExistingPeriodicWorkPolicy.UPDATE, periodic)
            }.onFailure { DiagLog.error(TAG, "提醒排程失败（本次未排任何提醒）", it) }
        }
    }

    /**
     * 精确闹钟。
     *
     * @return true = 已用 AlarmManager 排好；false = 没有精确闹钟权限，调用方应退回 WorkManager
     */
    // 第 160 行已经拦掉了「没有精确闹钟权限」的情况，
    // 之后调用 setExactAndAllowWhileIdle 才是安全的。lint 不跨语句推理该守卫。
    @Suppress("MissingPermission")
    private fun scheduleExact(
        title: String,
        text: String,
        at: LocalDateTime,
        quietStart: Int,
        quietEnd: Int,
        /** 关联的课程 id；<= 0 表示这条通知点进去只打开 App（如每日摘要）。 */
        courseId: Long = 0L,
        dayOfWeek: Int = 0
    ): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) return false

        val id = (title + at.toString()).hashCode()
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(ReminderReceiver.EXTRA_TITLE, title)
            putExtra(ReminderReceiver.EXTRA_TEXT, text)
            putExtra(ReminderReceiver.EXTRA_ID, id)
            putExtra(ReminderReceiver.EXTRA_QUIET_START, quietStart)
            putExtra(ReminderReceiver.EXTRA_QUIET_END, quietEnd)
            putExtra(ReminderReceiver.EXTRA_COURSE_ID, courseId)
            putExtra(ReminderReceiver.EXTRA_DAY_OF_WEEK, dayOfWeek)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return runCatching {
            // setExactAndAllowWhileIdle：Doze 下也能准时（有每小时配额，课表提醒够用）
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            true
        }.getOrDefault(false)
    }

    private fun minutesToTime(m: Int): LocalTime =
        LocalTime.of((m / 60).coerceIn(0, 23), (m % 60).coerceIn(0, 59))

    companion object {
        /**
         * 共享一个 IO scope：原来每次 `ReminderScheduler(ctx)` 都新建一个
         * 永不取消的 CoroutineScope，调 20 次就漏 20 个。
         */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** 系统是否允许精确闹钟（Android 12+ 需要用户在设置里授权）。 */
        fun canScheduleExact(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
            return am.canScheduleExactAlarms()
        }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "课前提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "上课前按提前量提醒，每晚推送次日摘要"
                    }
                )
            }
        }

        /** 常驻通知的通道 id。与课前提醒分开，用户可以在系统里单独关掉常驻条而不影响提醒。 */
        const val KEEPALIVE_CHANNEL_ID = "keep_alive"

        /**
         * 常驻通知通道：**IMPORTANCE_MIN**，静音、不弹、不亮屏、不在锁屏显示。
         *
         * 为什么要最低重要级：这条通知的唯一作用是「让进程不被随手清掉」，
         * 用户不该因为它被持续打扰。用 DEFAULT 会在每次重建时响一声，
         * 那就从「后台保活」变成了「骚扰」。
         */
        fun ensureKeepAliveChannel(context: Context) {
            // minSdk 是 26，通知通道 API 恒可用，无需版本判断。
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(KEEPALIVE_CHANNEL_ID) != null) return
            nm.createNotificationChannel(
                NotificationChannel(
                    KEEPALIVE_CHANNEL_ID,
                    "后台运行",
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = "保持课表提醒准时送达，不会发出声音"
                    setShowBadge(false)
                    enableLights(false)
                    enableVibration(false)
                    lockscreenVisibility = Notification.VISIBILITY_SECRET
                }
            )
        }

        /**
         * 通知点击的落点。
         *
         * courseId > 0 → 显式 action + id，MainActivity 解析后打开该课详情。
         * courseId == 0（每日摘要等）→ 只打开 App 首页。
         *
         * requestCode 用 id：不同课程的通知各有独立 PendingIntent，
         * 否则后一条会覆盖前一条的 extras，点哪条都开同一门课。
         */
        private fun contentIntentFor(
            context: Context,
            courseId: Long,
            dayOfWeek: Int,
            requestCode: Int
        ): PendingIntent {
            val intent = if (courseId > 0L) {
                Intent(context, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_OPEN_COURSE
                    putExtra(MainActivity.EXTRA_COURSE_ID, courseId)
                    putExtra(MainActivity.EXTRA_DAY_OF_WEEK, dayOfWeek)
                    // singleTask：已在栈顶时复用实例走 onNewIntent，不再叠一层
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            } else {
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            }
            val req = if (courseId > 0L) courseId.hashCode() else requestCode
            return PendingIntent.getActivity(
                context,
                req,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        /**
         * 免打扰：`start == end` 表示关闭；跨零点（22:00–07:00）也要判对。
         */
        fun inQuietHours(nowMinute: Int, start: Int, end: Int): Boolean {
            if (start == end) return false
            return if (start < end) nowMinute in start until end
            else nowMinute >= start || nowMinute < end
        }

        // areNotificationsEnabled() 为 true 即表示 POST_NOTIFICATIONS 已授予
        // （Android 13+）或系统通知总开关未关闭 —— 函数内部用 if 拦掉了未授权的情况。
        fun notify(
            context: Context,
            title: String,
            text: String,
            id: Int,
            quietStart: Int = 0,
            quietEnd: Int = 0,
            /** 课程 id；> 0 时点通知直达该课详情。 */
            courseId: Long = 0L,
            dayOfWeek: Int = 0
        ) {
            if (inQuietHours(WeekMath.nowMinute(), quietStart, quietEnd)) return
            ensureChannel(context)
            val n = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(text)
                // 展开后显示完整信息（教室 + 教师 + 周次），折叠态只显示一行
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(contentIntentFor(context, courseId, dayOfWeek, id))
                .build()
            // 用户拒绝通知权限后，notify() **不会抛异常**，只是静默丢弃
            // ——这正是「提醒设了却从不响、日志里毫无痕迹」的原因。
            // 先查一次开关状态并留日志，让这个失败在诊断里可见。
            val enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
            if (!enabled) {
                DiagLog.warn(TAG, "通知权限未开启，本次提醒被系统丢弃：$title")
                return
            }
            // areNotificationsEnabled() 为 true 就表示 POST_NOTIFICATIONS 已授予
            // （Android 13+）或系统通知未被关闭 —— 上面已经拦掉了未授权的情况。
            // lint 无法把那个前置判断与这里的调用关联起来，故显式标注。
            // 注：规则 id 是 NotificationPermission（不是 MissingPermission）。
            @Suppress("NotificationPermission")
            runCatching {
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n)
            }.onFailure {
                DiagLog.warn(TAG, "通知发送失败：$title", it)
            }
        }

        /** 通知是否可用（供设置页展示「提醒不生效」的常驻提示）。 */
        fun notificationsEnabled(context: Context): Boolean =
            NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
}

