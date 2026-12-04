package com.kexi.timetable.data.repo

import androidx.room.withTransaction
import com.kexi.timetable.core.log.DiagLog
import com.kexi.timetable.data.db.AppDatabase
import com.kexi.timetable.data.db.entity.ImportBatchEntity
import com.kexi.timetable.data.io.BackupPayload
import com.kexi.timetable.data.io.RestoreResult
import com.kexi.timetable.data.prefs.Settings
import com.kexi.timetable.data.prefs.SettingsStore
import com.kexi.timetable.domain.model.CalendarEvent
import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.model.Timetable
import com.kexi.timetable.domain.schedule.CourseWithSlots
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/**
 * 课表数据门面。
 *
 * 对外 API（public 成员签名、返回类型、抛出的异常）与此前完全一致，内部按职责
 * 委托给同包 6 个类：读查询 [ScheduleStore]、写入与事务 [CourseWriter]、冲突护栏
 * [OverlapGuard]、备份恢复 [BackupService]、数据清洗 [DataCleaner]、播种
 * [SeedInitializer]。依赖方向单向：门面 → 6 个类。
 */
class KexiRepository(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore
) {
    private val seedInitializer = SeedInitializer(db, settingsStore)
    private val semesterWriter = SemesterWriter(db, settingsStore)
    private val calendarWriter = CalendarWriter(db)
    private val scheduleStore = ScheduleStore(db, settingsStore) {
        semesterWriter.createDefaultScheme()
    }
    private val courseWriter = CourseWriter(
        db,
        db.courseDao(),
        db.exceptionDao(),
        db.importDao(),
        OverlapGuard(db.courseDao())
    )
    private val backupService = BackupService(db, settingsStore)
    private val dataCleaner = DataCleaner(db, settingsStore)

    val settings: Flow<Settings> = scheduleStore.settings

    // ---------------- 读 ----------------

    fun observeSemesters(): Flow<List<Semester>> = scheduleStore.observeSemesters()

    fun observeTimetables(semesterId: Long): Flow<List<Timetable>> =
        scheduleStore.observeTimetables(semesterId)

    suspend fun timetablesOf(semesterId: Long): List<Timetable> =
        scheduleStore.timetablesOf(semesterId)

    fun observeCourses(timetableId: Long): Flow<List<CourseWithSlots>> =
        scheduleStore.observeCourses(timetableId)

    fun observeExceptions(timetableId: Long): Flow<List<DayException>> =
        scheduleStore.observeExceptions(timetableId)

    fun observeImportBatches(): Flow<List<ImportBatchEntity>> =
        scheduleStore.observeImportBatches()

    suspend fun timetableById(id: Long): Timetable? = scheduleStore.timetableById(id)

    suspend fun currentSemester(): Semester? = scheduleStore.currentSemester()

    suspend fun currentTimetable(semesterId: Long): Timetable? =
        scheduleStore.currentTimetable(semesterId)

    suspend fun schemeFor(timetable: Timetable?): SectionScheme =
        scheduleStore.schemeFor(timetable)

    suspend fun coursesOf(timetableId: Long): List<CourseWithSlots> =
        scheduleStore.coursesOf(timetableId)

    suspend fun exceptionsOf(timetableId: Long): List<DayException> =
        scheduleStore.exceptionsOf(timetableId)

    suspend fun schemes(): List<SectionScheme> = scheduleStore.schemes()

    fun observeEvents(timetableId: Long): Flow<List<CalendarEvent>> =
        scheduleStore.observeEvents(timetableId)

    // ---------------- 写：课程 ----------------

    suspend fun saveCourses(
        items: List<Pair<Course, List<CourseSlot>>>,
        importBatchId: Long? = null
    ) = courseWriter.saveCourses(items, importBatchId)

    suspend fun saveCourse(course: Course, slots: List<CourseSlot>): Long =
        courseWriter.saveCourse(course, slots)

    suspend fun deleteCourse(courseId: Long) = courseWriter.deleteCourse(courseId)

    suspend fun setStarred(courseId: Long, starred: Boolean) =
        courseWriter.setStarred(courseId, starred)

    suspend fun wipeAll(timetableId: Long) = courseWriter.wipeAll(timetableId)

    /**
     * 导入落库：**批次记录与全部课程在同一个事务里提交**。
     *
     * 原来调用方是「先 `createImportBatch`，再逐门 `saveCourseInBatch`」。
     * 那三步各自独立提交，第 K 门失败时：
     *  - 前 K-1 门已经进了课表，用户看到的却是「导入失败」；
     *  - 批次记录的 `courseCount` 是总门数，与实际入库数对不上，
     *    设置页的导入历史会显示一个不存在的条数，撤销也只删得掉已入库的那几门。
     *
     * 实现留在门面而非 [CourseWriter]：`ImportAtomicityGuardTest` 用源码断言
     * 锁住了本文件里这一步必须是单个事务，因此不能拆成「门面委托 + 同类内部事务」。
     *
     * @return 新建的批次 id
     */
    suspend fun commitImportBatch(
        source: String,
        courseCount: Int,
        courses: List<Pair<Course, List<CourseSlot>>>
    ): Long = try {
        db.withTransaction {
            val batchId = db.importDao().insertBatch(
                ImportBatchEntity(source = source, courseCount = courseCount)
            )
            courses.forEach { (course, slots) ->
                courseWriter.saveCourseInternal(course, slots, importBatchId = batchId)
            }
            batchId
        }
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        // 取消不是失败：不走下面的 error 日志，原样穿透让协程收尾。
        throw e
    } catch (e: Throwable) {
        // 记日志后**重抛**：事务已回滚，但调用方仍要知道失败（不能吞）。
        DiagLog.error(REPO_TAG, "导入落库事务失败（source=$source, 课程数=$courseCount）", e)
        throw e
    }

    suspend fun undoBatch(batchId: Long) = courseWriter.undoBatch(batchId)

    // ---------------- 数据清洗 ----------------

    suspend fun dedupeOverlappingSlots(): Int = dataCleaner.dedupeOverlappingSlots()

    suspend fun repairLegacySchemes() = dataCleaner.repairLegacySchemes()

    // ---------------- 备份恢复 ----------------

    suspend fun restoreBackup(payload: BackupPayload): RestoreResult =
        backupService.restoreBackup(payload)

    // ---------------- 日程 ----------------

    suspend fun addEvent(e: CalendarEvent): Long = calendarWriter.addEvent(e)

    suspend fun deleteEvent(id: Long) = calendarWriter.deleteEvent(id)

    // ---------------- 例外日 ----------------

    suspend fun addException(e: DayException) = calendarWriter.addException(e)

    suspend fun removeException(id: Long) = calendarWriter.removeException(id)

    // ---------------- 学期 / 课表 / 节次方案 ----------------

    suspend fun createSemester(name: String, start: LocalDate, totalWeeks: Int): Long =
        semesterWriter.createSemester(name, start, totalWeeks)

    suspend fun updateSemester(s: Semester) = semesterWriter.updateSemester(s)

    suspend fun deleteSemester(id: Long) = semesterWriter.deleteSemester(id)

    suspend fun createTimetable(semesterId: Long, name: String): Long =
        semesterWriter.createTimetable(semesterId, name)

    suspend fun createDefaultScheme(): Long = semesterWriter.createDefaultScheme()

    suspend fun saveScheme(scheme: SectionScheme) = semesterWriter.saveScheme(scheme)

    suspend fun ensureSeeded() = seedInitializer.ensureSeeded()

    companion object {
        /** 按当前日期给出学期名：1–7 月春季，8–12 月秋季。避免写死年份过期。 */
        fun suggestSemesterName(date: LocalDate = LocalDate.now()): String =
            computeSemesterName(date)
    }
}