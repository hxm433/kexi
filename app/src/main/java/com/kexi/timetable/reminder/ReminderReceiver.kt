package com.kexi.timetable.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 精确闹钟的落点。
 *
 * 课程提醒是**卡点**场景（课前 10 分钟），WorkManager 在 Doze 下会延迟十几分钟甚至不来，
 * 所以主路径改成 `AlarmManager.setExactAndAllowWhileIdle`，这个 receiver 负责到点弹通知。
 *
 * 这个 receiver 是 `exported=false`，不会被外部伪造。但收到的 extras 仍只当
 * 「展示用的字符串 + 一个课程 id」处理：真正的课程数据由 MainActivity 拿 id 回库查，
 * 不信任这里传进来的任何内容。
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: return
        val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        val id = intent.getIntExtra(EXTRA_ID, title.hashCode())
        val quietStart = intent.getIntExtra(EXTRA_QUIET_START, 0)
        val quietEnd = intent.getIntExtra(EXTRA_QUIET_END, 0)
        val courseId = intent.getLongExtra(EXTRA_COURSE_ID, 0L)
        val dayOfWeek = intent.getIntExtra(EXTRA_DAY_OF_WEEK, 0)

        ReminderScheduler.notify(
            context, title, text, id, quietStart, quietEnd,
            courseId = courseId, dayOfWeek = dayOfWeek
        )
    }

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        const val EXTRA_ID = "id"
        const val EXTRA_QUIET_START = "quietStart"
        const val EXTRA_QUIET_END = "quietEnd"

        /** 课程 id：通知点击后跳转到这门课的详情页。0 = 不跳详情。 */
        const val EXTRA_COURSE_ID = "courseId"

        /** 该课程落在周几，详情页用它定位到具体那一次。 */
        const val EXTRA_DAY_OF_WEEK = "dayOfWeek"
    }
}
