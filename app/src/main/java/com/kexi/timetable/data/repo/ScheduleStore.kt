package com.kexi.timetable.data.repo

import com.kexi.timetable.data.db.AppDatabase

import com.kexi.timetable.data.db.entity.ImportBatchEntity
import com.kexi.timetable.data.prefs.Settings
import com.kexi.timetable.data.prefs.SettingsStore
import com.kexi.timetable.domain.model.CalendarEvent
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.model.Timetable
import com.kexi.timetable.domain.schedule.CourseWithSlots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** 只读查询：所有 observeXxx / 一次性快照 / 当前学期与课表的解析。 */
internal class ScheduleStore(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore,
    /** 无节次方案时由门面注入的「建默认方案」动作，避免本类反向依赖 SeedInitializer。 */
    private val createDefaultScheme: suspend () -> Long
) {
    private val semesterDao = db.semesterDao()
    private val timetableDao = db.timetableDao()
    private val sectionDao = db.sectionDao()
    private val courseDao = db.courseDao()
    private val exceptionDao = db.exceptionDao()
    private val importDao = db.importDao()

    val settings: Flow<Settings> = settingsStore.flow

    fun observeSemesters(): Flow<List<Semester>> =
        semesterDao.observeAll().map { list -> list.map { it.toDomain() } }

    fun observeTimetables(semesterId: Long): Flow<List<Timetable>> =
        timetableDao.observeBySemester(semesterId).map { list -> list.map { it.toDomain() } }

    /**
     * 一次性快照。
     *
     * ContentProvider 这类「查一次就走」的入口不要为了拿快照开 Flow ——
     * 订阅、首帧、取消一整套开销比一次 SELECT 大得多。
     */
    suspend fun timetablesOf(semesterId: Long): List<Timetable> =
        timetableDao.bySemester(semesterId).map { it.toDomain() }

    fun observeCourses(timetableId: Long): Flow<List<CourseWithSlots>> =
        courseDao.observeWithTimes(timetableId).map { list ->
            list.map { rel ->
                CourseWithSlots(
                    course = rel.course.toDomain(),
                    slots = rel.times.map { it.toDomain() }
                )
            }
        }

    fun observeExceptions(timetableId: Long): Flow<List<DayException>> =
        exceptionDao.observeAll(timetableId).map { list -> list.map { it.toDomain() } }

    fun observeImportBatches(): Flow<List<ImportBatchEntity>> = importDao.observeBatches()

    suspend fun timetableById(id: Long): Timetable? = timetableDao.byId(id)?.toDomain()

    suspend fun currentSemester(): Semester? {
        val all = semesterDao.all()
        if (all.isEmpty()) return null
        val id = settingsStore.flow.first().currentSemesterId
        return (all.firstOrNull { it.id == id } ?: all.first()).toDomain()
    }

    suspend fun currentTimetable(semesterId: Long): Timetable? {
        val list = timetableDao.bySemester(semesterId)
        if (list.isEmpty()) return null
        val id = settingsStore.flow.first().currentTimetableId
        return (list.firstOrNull { it.id == id } ?: list.first()).toDomain()
    }

    suspend fun schemeFor(timetable: Timetable?): SectionScheme {
        val schemeId = timetable?.schemeId
            ?: sectionDao.schemes().firstOrNull()?.id
            ?: createDefaultScheme()
        val entity = sectionDao.scheme(schemeId) ?: run {
            val id = createDefaultScheme()
            sectionDao.scheme(id)!!
        }
        val slots = sectionDao.slots(entity.id).map { it.toDomain() }
        return entity.toDomain(slots)
    }

    suspend fun coursesOf(timetableId: Long): List<CourseWithSlots> =
        courseDao.withTimes(timetableId).map { rel ->
            CourseWithSlots(rel.course.toDomain(), rel.times.map { it.toDomain() })
        }

    fun observeEvents(timetableId: Long): Flow<List<CalendarEvent>> =
        db.calendarDao().observeAll(timetableId).map { list ->
            list.map {
                CalendarEvent(
                    it.id, it.timetableId, it.title, it.location, it.note,
                    it.dateEpochDay, it.startMinute, it.endMinute, it.allDay, it.done
                )
            }
        }

    suspend fun exceptionsOf(timetableId: Long): List<DayException> =
        exceptionDao.all(timetableId).map { it.toDomain() }

    suspend fun schemes(): List<SectionScheme> =
        sectionDao.schemes().map { e -> e.toDomain(sectionDao.slots(e.id).map { it.toDomain() }) }

    }