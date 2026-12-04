package com.kexi.timetable.reminder

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.kexi.timetable.KexiApp
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.domain.schedule.OccurrenceBuilder
import com.kexi.timetable.domain.time.WeekMath
import kotlinx.coroutines.flow.first
import java.time.LocalDate

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val title = inputData.getString("title") ?: return Result.success()
        val text = inputData.getString("text").orEmpty()
        val settings = catchingCancellable {
            (applicationContext as KexiApp).container.repo.settings.first()
        }.getOrNull()
        ReminderScheduler.notify(
            applicationContext, title, text,
            inputData.getInt("id", title.hashCode()),
            settings?.quietStart ?: 0, settings?.quietEnd ?: 0,
            courseId = inputData.getLong("courseId", 0L),
            dayOfWeek = inputData.getInt("dayOfWeek", 0)
        )
        return Result.success()
    }
}

class DailySummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? KexiApp ?: return Result.success()
        val repo = app.container.repo
        val settings = repo.settings.first()
        if (!settings.reminderEnabled) return Result.success()

        val semester = repo.currentSemester() ?: return Result.success()
        val timetable = repo.currentTimetable(semester.id) ?: return Result.success()
        val scheme = repo.schemeFor(timetable)
        val courses = repo.coursesOf(timetable.id)
        val exceptions = repo.exceptionsOf(timetable.id)
        val tomorrow = LocalDate.now().plusDays(1)
        val occ = OccurrenceBuilder.buildForDate(tomorrow, semester, courses, exceptions, scheme)

        val text = if (occ.isEmpty()) "明天没课，好好休息"
        else occ.joinToString("；") { "${WeekMath.formatMinute(it.startMinute)} ${it.name}" }

        ReminderScheduler.notify(
            applicationContext, "明天 ${occ.size} 节课", text, 9001,
            settings.quietStart, settings.quietEnd
        )
        return Result.success()
    }
}