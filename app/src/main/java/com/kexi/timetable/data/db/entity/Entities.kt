package com.kexi.timetable.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "semester")
data class SemesterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startEpochDay: Long,
    val totalWeeks: Int = 20,
    val archived: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "timetable",
    foreignKeys = [
        ForeignKey(
            entity = SemesterEntity::class,
            parentColumns = ["id"],
            childColumns = ["semesterId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("semesterId")]
)
data class TimetableEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val semesterId: Long,
    val name: String,
    val sortOrder: Int = 0,
    val schemeId: Long? = null,
    val colorSeed: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "section_scheme")
data class SectionSchemeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val uniform: Boolean = true,
    val firstStartMinute: Int = 8 * 60,
    val sectionMinutes: Int = 45,
    val breakMinutes: Int = 10,
    val slotCount: Int = 12
)

@Entity(
    tableName = "section_slot",
    foreignKeys = [
        ForeignKey(
            entity = SectionSchemeEntity::class,
            parentColumns = ["id"],
            childColumns = ["schemeId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("schemeId")]
)
data class SectionSlotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val schemeId: Long,
    val idx: Int,
    val startMinute: Int,
    val endMinute: Int,
    val kind: Int = 0,
    val label: String = ""
)

@Entity(
    tableName = "course",
    foreignKeys = [
        ForeignKey(
            entity = TimetableEntity::class,
            parentColumns = ["id"],
            childColumns = ["timetableId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("timetableId")]
)
data class CourseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timetableId: Long,
    val name: String,
    val teacher: String = "",
    val room: String = "",
    val note: String = "",
    val category: Int = 0,
    val colorArgb: Int = 0,
    val credit: Float = 0f,
    val starred: Boolean = false,
    val reminderLead: Int? = null,
    val importBatchId: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "course_time",
    foreignKeys = [
        ForeignKey(
            entity = CourseEntity::class,
            parentColumns = ["id"],
            childColumns = ["courseId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("courseId"), Index("dayOfWeek", "startSection")]
)
data class CourseTimeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val courseId: Long,
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val weeksMask: Long,
    val roomOverride: String? = null,
    val teacherOverride: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "day_exception",
    foreignKeys = [
        ForeignKey(
            entity = TimetableEntity::class,
            parentColumns = ["id"],
            childColumns = ["timetableId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("timetableId", "dateEpochDay"), Index("timetableId", "targetEpochDay")]
)
data class DayExceptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timetableId: Long,
    val dateEpochDay: Long,
    val kind: Int,
    val courseId: Long? = null,
    val courseTimeId: Long? = null,
    val targetEpochDay: Long? = null,
    val targetStartSection: Int? = null,
    val targetEndSection: Int? = null,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "import_batch")
data class ImportBatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String,
    val courseCount: Int,
    val createdAt: Long = System.currentTimeMillis()
)

/** 日程：与课程同屏的独立条目（对应 WakeUp 的 ManualCalendarBean，但只保留本地够用的字段）。 */
@Entity(
    tableName = "calendar_event",
    foreignKeys = [
        ForeignKey(
            entity = TimetableEntity::class,
            parentColumns = ["id"],
            childColumns = ["timetableId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("timetableId", "dateEpochDay")]
)
data class CalendarEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timetableId: Long,
    val title: String,
    val location: String = "",
    val note: String = "",
    val dateEpochDay: Long,
    val startMinute: Int,
    val endMinute: Int,
    val allDay: Boolean = false,
    val colorArgb: Int = 0,
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)
