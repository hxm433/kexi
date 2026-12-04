package com.kexi.timetable.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.migration.Migration
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.kexi.timetable.data.db.dao.CalendarEventDao
import com.kexi.timetable.data.db.dao.CourseDao
import com.kexi.timetable.data.db.dao.ExceptionDao
import com.kexi.timetable.data.db.dao.ImportDao
import com.kexi.timetable.data.db.dao.SectionDao
import com.kexi.timetable.data.db.dao.SemesterDao
import com.kexi.timetable.data.db.dao.TimetableDao
import com.kexi.timetable.data.db.entity.CalendarEventEntity
import com.kexi.timetable.data.db.entity.CourseEntity
import com.kexi.timetable.data.db.entity.CourseTimeEntity
import com.kexi.timetable.data.db.entity.DayExceptionEntity
import com.kexi.timetable.data.db.entity.ImportBatchEntity
import com.kexi.timetable.data.db.entity.SectionSchemeEntity
import com.kexi.timetable.data.db.entity.SectionSlotEntity
import com.kexi.timetable.data.db.entity.SemesterEntity
import com.kexi.timetable.data.db.entity.TimetableEntity

@Database(
    entities = [
        SemesterEntity::class,
        TimetableEntity::class,
        SectionSchemeEntity::class,
        SectionSlotEntity::class,
        CourseEntity::class,
        CourseTimeEntity::class,
        DayExceptionEntity::class,
        ImportBatchEntity::class,
        CalendarEventEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun semesterDao(): SemesterDao
    abstract fun timetableDao(): TimetableDao
    abstract fun sectionDao(): SectionDao
    abstract fun courseDao(): CourseDao
    abstract fun exceptionDao(): ExceptionDao
    abstract fun importDao(): ImportDao
    abstract fun calendarDao(): CalendarEventDao

    companion object {
        const val NAME = "kexi.db"

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .fallbackToDestructiveMigration()
                .build()

        /** v2：加入日程表。 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `calendar_event` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`timetableId` INTEGER NOT NULL, `title` TEXT NOT NULL, `location` TEXT NOT NULL, " +
                        "`note` TEXT NOT NULL, `dateEpochDay` INTEGER NOT NULL, `startMinute` INTEGER NOT NULL, " +
                        "`endMinute` INTEGER NOT NULL, `allDay` INTEGER NOT NULL, `colorArgb` INTEGER NOT NULL, " +
                        "`done` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`timetableId`) REFERENCES `timetable`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_calendar_event_timetableId_dateEpochDay` ON `calendar_event` (`timetableId`, `dateEpochDay`)")
            }
        }

        /**
         * v3：清掉备份恢复写进来的字面量 `"null"`。
         *
         * 根因是 `JSONObject.optString(key)` 会把 JSON 的 null 读成字符串 `"null"`，
         * 恢复一次备份，教师/教室就全变成 `null` 三个字母。解码那边已经修了，
         * 这里把已经写坏的行洗一遍，用户不用重装。
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE `course` SET `teacher`='' WHERE `teacher`='null'")
                db.execSQL("UPDATE `course` SET `room`='' WHERE `room`='null'")
                db.execSQL("UPDATE `course` SET `note`='' WHERE `note`='null'")
                db.execSQL("UPDATE `course_time` SET `teacherOverride`=NULL WHERE `teacherOverride`='null'")
                db.execSQL("UPDATE `course_time` SET `roomOverride`=NULL WHERE `roomOverride`='null'")
                db.execSQL("UPDATE `section_scheme` SET `name`='默认' WHERE `name`='null'")
                db.execSQL("UPDATE `semester` SET `name`='未命名学期' WHERE `name`='null'")
                db.execSQL("UPDATE `timetable` SET `name`='我的课表' WHERE `name`='null'")
                db.execSQL("UPDATE `day_exception` SET `note`='' WHERE `note`='null'")
            }
        }
    }
}
