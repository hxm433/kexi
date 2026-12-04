package com.kexi.timetable.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import com.kexi.timetable.reminder.ReminderScheduler

/**
 * 课表数据变了之后的副作用：重排提醒。
 *
 * 原来这句散落在保存课程、删除、拖动、拉伸、导入、插入午休六处。
 * 现在统一走这里，并且做 300ms 合并：连续拖动时只在停手后跑一次。
 */
object ScheduleSync {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null

    @Synchronized
    fun onScheduleChanged(context: Context) {
        val app = context.applicationContext
        pending?.cancel()
        pending = scope.launch {
            delay(300)
            // 注意 rescheduleAll() 是**非 suspend** 的 fire-and-forget：它内部自己
            // `scope.launch{}` 再包 runCatching，异常发生在那条独立协程里。
            // 所以这里**不该**再包 runCatching —— 它什么也捕获不到，只会让后来的人
            // 误以为这条调用受保护（已用最小复现验证：外层 try/catch 捕获到内部协程
            // 异常 = false）。保留它等于制造安全假象。
            ReminderScheduler(app).rescheduleAll()
        }
    }
}
