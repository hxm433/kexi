package com.kexi.timetable.data.repo

import androidx.room.withTransaction
import com.kexi.timetable.data.db.AppDatabase
import com.kexi.timetable.data.db.entity.SemesterEntity
import com.kexi.timetable.data.db.entity.TimetableEntity
import com.kexi.timetable.data.prefs.SettingsStore
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.Semester
import kotlinx.coroutines.flow.first
import java.time.LocalDate

/** 学期 / 课表 / 节次方案的写入。 */
internal class SemesterWriter(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore
) {
    private val semesterDao = db.semesterDao()
    private val timetableDao = db.timetableDao()
    private val sectionDao = db.sectionDao()

    suspend fun createSemester(name: String, start: LocalDate, totalWeeks: Int): Long {
        // 与 restoreBackup 同理：DataStore 指针不能在 Room 事务里写。
        // 事务内只建数据，返回两个新 id；提交成功后再设指针。
        val (semesterId, timetableId) = db.withTransaction {
            val id = semesterDao.insert(
                SemesterEntity(
                    name = name,
                    startEpochDay = start.toEpochDay(),
                    totalWeeks = totalWeeks
                )
            )
            val ttId = timetableDao.insert(
                TimetableEntity(
                    semesterId = id,
                    name = "我的课表",
                    sortOrder = 0,
                    schemeId = sectionDao.schemes().firstOrNull()?.id
                )
            )
            id to ttId
        }
        settingsStore.setCurrentSemester(semesterId)
        settingsStore.setCurrentTimetable(timetableId)
        return semesterId
    }

    suspend fun updateSemester(s: Semester) = semesterDao.update(s.toEntity())

    suspend fun deleteSemester(id: Long) = semesterDao.delete(id)

    suspend fun createTimetable(semesterId: Long, name: String): Long {
        val order = timetableDao.nextSortOrder(semesterId)
        return timetableDao.insert(
            TimetableEntity(
                semesterId = semesterId,
                name = name,
                sortOrder = order,
                schemeId = sectionDao.schemes().firstOrNull()?.id
            )
        )
    }

    suspend fun createDefaultScheme(): Long {
        // 默认按「上午 / 下午 / 晚上」三段各自起排，起点取用户的设置（可改，不是硬编码）。
        //
        // 不再用 `uniform = true`（从 08:00 一路连排）：那样第 5 节会排在 11:40，
        // 下午第一节课落在中午，与真实作息不符。详见 SectionScheme.grouped 的注释。
        val st = settingsStore.flow.first()
        val base = SectionScheme.grouped(
            morningStart = st.morningStartMinute,
            afternoonStart = st.afternoonStartMinute,
            eveningStart = st.eveningStartMinute
        )
        val id = sectionDao.insertScheme(base.copy(id = 0).toEntity())
        sectionDao.replaceSlots(id, base.effectiveSlots().map { it.toEntity(id) })
        return id
    }

    suspend fun saveScheme(scheme: SectionScheme) {
        sectionDao.updateScheme(scheme.toEntity())
        sectionDao.replaceSlots(scheme.id, scheme.effectiveSlots().map { it.toEntity(scheme.id) })
    }
}