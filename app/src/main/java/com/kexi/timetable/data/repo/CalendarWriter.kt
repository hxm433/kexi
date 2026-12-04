package com.kexi.timetable.data.repo

import com.kexi.timetable.data.db.AppDatabase
import com.kexi.timetable.data.db.entity.CalendarEventEntity
import com.kexi.timetable.domain.model.CalendarEvent
import com.kexi.timetable.domain.model.DayException

/** 日程与例外日的写入。 */
internal class CalendarWriter(private val db: AppDatabase) {
    private val exceptionDao = db.exceptionDao()

    suspend fun addEvent(e: CalendarEvent): Long =
        db.calendarDao().insert(
            CalendarEventEntity(
                timetableId = e.timetableId, title = e.title, location = e.location, note = e.note,
                dateEpochDay = e.dateEpochDay, startMinute = e.startMinute, endMinute = e.endMinute,
                allDay = e.allDay, done = e.done
            )
        )

    suspend fun deleteEvent(id: Long) = db.calendarDao().delete(id)

    suspend fun addException(e: DayException) {
        exceptionDao.insert(e.toEntity())
    }

    suspend fun removeException(id: Long) = exceptionDao.delete(id)
}