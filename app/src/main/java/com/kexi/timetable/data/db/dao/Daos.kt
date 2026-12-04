package com.kexi.timetable.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import com.kexi.timetable.data.db.entity.CalendarEventEntity
import com.kexi.timetable.data.db.entity.CourseEntity
import com.kexi.timetable.data.db.entity.CourseTimeEntity
import com.kexi.timetable.data.db.entity.DayExceptionEntity
import com.kexi.timetable.data.db.entity.ImportBatchEntity
import com.kexi.timetable.data.db.entity.SectionSchemeEntity
import com.kexi.timetable.data.db.entity.SectionSlotEntity
import com.kexi.timetable.data.db.entity.SemesterEntity
import com.kexi.timetable.data.db.entity.TimetableEntity
import com.kexi.timetable.data.db.relation.CourseWithTimes

@Dao
interface SemesterDao {

    @Query("SELECT * FROM semester ORDER BY archived ASC, startEpochDay DESC")
    fun observeAll(): Flow<List<SemesterEntity>>

    @Query("SELECT * FROM semester ORDER BY archived ASC, startEpochDay DESC")
    suspend fun all(): List<SemesterEntity>

    @Query("SELECT * FROM semester WHERE id = :id")
    suspend fun byId(id: Long): SemesterEntity?

    @Insert
    suspend fun insert(s: SemesterEntity): Long

    @Update
    suspend fun update(s: SemesterEntity)

    @Query("DELETE FROM semester WHERE id = :id")
    suspend fun delete(id: Long)

    /** 备份恢复用：整表清空。 */
    @Query("DELETE FROM semester")
    suspend fun deleteAll()
}

@Dao
interface TimetableDao {

    @Query("SELECT * FROM timetable WHERE semesterId = :sid ORDER BY sortOrder ASC, id ASC")
    fun observeBySemester(sid: Long): Flow<List<TimetableEntity>>

    @Query("SELECT * FROM timetable WHERE semesterId = :sid ORDER BY sortOrder ASC, id ASC")
    suspend fun bySemester(sid: Long): List<TimetableEntity>

    @Query("SELECT * FROM timetable WHERE id = :id")
    suspend fun byId(id: Long): TimetableEntity?

    @Insert
    suspend fun insert(t: TimetableEntity): Long

    @Update
    suspend fun update(t: TimetableEntity)

    @Query("DELETE FROM timetable")
    suspend fun deleteAllRows()

    @Query("DELETE FROM timetable WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM timetable WHERE semesterId = :sid")
    suspend fun nextSortOrder(sid: Long): Int
}

@Dao
interface SectionDao {

    @Query("SELECT * FROM section_scheme ORDER BY id ASC")
    suspend fun schemes(): List<SectionSchemeEntity>

    @Query("SELECT * FROM section_scheme WHERE id = :id")
    suspend fun scheme(id: Long): SectionSchemeEntity?

    @Query("SELECT * FROM section_slot WHERE schemeId = :schemeId ORDER BY idx ASC")
    suspend fun slots(schemeId: Long): List<SectionSlotEntity>

    @Insert
    suspend fun insertScheme(s: SectionSchemeEntity): Long

    @Update
    suspend fun updateScheme(s: SectionSchemeEntity)

    @Insert
    suspend fun insertSlots(list: List<SectionSlotEntity>)

    @Query("DELETE FROM section_slot WHERE schemeId = :schemeId")
    suspend fun deleteSlots(schemeId: Long)

    @Transaction
    suspend fun replaceSlots(schemeId: Long, list: List<SectionSlotEntity>) {
        deleteSlots(schemeId)
        insertSlots(list)
    }

    @Query("DELETE FROM section_scheme")
    suspend fun deleteAllSchemes()

    @Query("DELETE FROM section_slot")
    suspend fun deleteAllSlots()
}

@Dao
interface CourseDao {

    @Transaction
    @Query("SELECT * FROM course WHERE timetableId = :tid ORDER BY createdAt ASC")
    fun observeWithTimes(tid: Long): Flow<List<CourseWithTimes>>

    @Transaction
    @Query("SELECT * FROM course WHERE timetableId = :tid ORDER BY createdAt ASC")
    suspend fun withTimes(tid: Long): List<CourseWithTimes>

    @Query("SELECT * FROM course WHERE id = :id")
    suspend fun byId(id: Long): CourseEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCourse(c: CourseEntity): Long

    @Update
    suspend fun updateCourse(c: CourseEntity)

    @Query("DELETE FROM course")
    suspend fun deleteAllRows()

    @Query("DELETE FROM course WHERE id = :id")
    suspend fun deleteCourse(id: Long)

    @Query("DELETE FROM course WHERE timetableId = :tid")
    suspend fun deleteAllCourses(tid: Long)

    @Query("DELETE FROM course WHERE importBatchId = :batchId")
    suspend fun deleteByBatch(batchId: Long)

    @Insert
    suspend fun insertTimes(list: List<CourseTimeEntity>): List<Long>

    @Query("DELETE FROM course_time WHERE courseId = :courseId")
    suspend fun deleteTimesOf(courseId: Long)

    /** 清洗旧重叠数据用：只删一条时段，不动课程本身。 */
    @Query("DELETE FROM course_time WHERE id = :id")
    suspend fun deleteTime(id: Long)

    @Query("UPDATE course SET starred = :starred WHERE id = :id")
    suspend fun setStarred(id: Long, starred: Boolean)
}

@Dao
interface ExceptionDao {

    @Query("SELECT * FROM day_exception WHERE timetableId = :tid ORDER BY dateEpochDay ASC")
    fun observeAll(tid: Long): Flow<List<DayExceptionEntity>>

    @Query("SELECT * FROM day_exception WHERE timetableId = :tid ORDER BY dateEpochDay ASC")
    suspend fun all(tid: Long): List<DayExceptionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(e: DayExceptionEntity): Long

    @Query("DELETE FROM day_exception")
    suspend fun deleteAllRows()

    @Query("DELETE FROM day_exception WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM day_exception WHERE timetableId = :tid")
    suspend fun deleteAll(tid: Long)
}

@Dao
interface CalendarEventDao {

    @Query("SELECT * FROM calendar_event WHERE timetableId = :tid ORDER BY dateEpochDay ASC, startMinute ASC")
    fun observeAll(tid: Long): Flow<List<CalendarEventEntity>>

    @Insert
    suspend fun insert(e: CalendarEventEntity): Long

    @Query("DELETE FROM calendar_event WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM calendar_event WHERE timetableId = :tid")
    suspend fun deleteAll(tid: Long)

    /** 覆盖式恢复前清库用：**不能**只按课表删，旧课表可能已经被删掉了。 */
    @Query("DELETE FROM calendar_event")
    suspend fun deleteAllRows()

    @Query("UPDATE calendar_event SET done = :done WHERE id = :id")
    suspend fun setDone(id: Long, done: Boolean)
}

@Dao
interface ImportDao {

    @Query("SELECT * FROM import_batch ORDER BY createdAt DESC")
    fun observeBatches(): Flow<List<ImportBatchEntity>>

    @Insert
    suspend fun insertBatch(b: ImportBatchEntity): Long

    @Query("DELETE FROM import_batch")
    suspend fun deleteAllBatches()

    @Query("DELETE FROM import_batch WHERE id = :id")
    suspend fun deleteBatch(id: Long)
}
