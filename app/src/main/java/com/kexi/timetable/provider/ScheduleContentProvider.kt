package com.kexi.timetable.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import java.time.LocalDate
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.domain.schedule.OccurrenceBuilder
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.KexiApp

/**
 * 只读接口：给桌面卡片、自动化工具、同签名构建取课表。
 *
 * 权限是 `signature`（见 AndroidManifest）：课表含学号、教师、教室，
 * 不能像 `normal` 那样「谁声明谁就能读」。第三方接入需要与课隙同签名。
 *
 *   content://com.kexi.timetable.provider/timetables
 *   content://com.kexi.timetable.provider/courses/<timetableId>
 *   content://com.kexi.timetable.provider/today/<timetableId>
 *   content://com.kexi.timetable.provider/next/<timetableId>
 */
class ScheduleContentProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.kexi.timetable.provider"
        private const val TIMETABLES = 1
        private const val COURSES = 2
        private const val TODAY = 3
        private const val NEXT = 4

        val COURSE_COLUMNS = arrayOf(
            "id", "name", "teacher", "room", "dayOfWeek",
            "startSection", "endSection", "weeks", "category", "credit"
        )
        val OCCURRENCE_COLUMNS = arrayOf(
            "id", "name", "teacher", "room", "startSection", "endSection",
            "startTime", "endTime", "dayOfWeek"
        )
        val TABLE_COLUMNS = arrayOf("id", "name", "semesterId", "semesterName", "week", "totalWeeks")
    }

    private fun match(uri: Uri): Pair<Int, Long> = when {
        uri.pathSegments.firstOrNull() == "timetables" -> TIMETABLES to 0L
        uri.pathSegments.firstOrNull() == "courses" -> COURSES to (uri.pathSegments.getOrNull(1)?.toLongOrNull() ?: 0L)
        uri.pathSegments.firstOrNull() == "today" -> TODAY to (uri.pathSegments.getOrNull(1)?.toLongOrNull() ?: 0L)
        uri.pathSegments.firstOrNull() == "next" -> NEXT to (uri.pathSegments.getOrNull(1)?.toLongOrNull() ?: 0L)
        else -> -1 to 0L
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        val repo = (ctx.applicationContext as KexiApp).container.repo
        val (kind, id) = match(uri)

        return kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            catchingCancellable {
                when (kind) {
                    TIMETABLES -> {
                        val cursor = MatrixCursor(TABLE_COLUMNS)
                        val semester = repo.currentSemester() ?: return@catchingCancellable cursor
                        val week = WeekMath.weekOf(LocalDate.now(), semester.startEpochDay)
                        repo.timetablesOf(semester.id).forEach { t ->
                            cursor.addRow(arrayOf(t.id, t.name, semester.id, semester.name, week, semester.totalWeeks))
                        }
                        cursor
                    }

                    COURSES -> {
                        val cursor = MatrixCursor(COURSE_COLUMNS)
                        val tid = if (id != 0L) id else currentTimetableId(repo)
                        repo.coursesOf(tid).forEach { c ->
                            c.slots.forEach { s ->
                                cursor.addRow(
                                    arrayOf(
                                        c.course.id, c.course.name, c.course.teacher, c.course.room,
                                        s.dayOfWeek, s.startSection, s.endSection, s.mask.display(),
                                        c.course.category, c.course.credit
                                    )
                                )
                            }
                        }
                        cursor
                    }

                    TODAY, NEXT -> {
                        val cursor = MatrixCursor(OCCURRENCE_COLUMNS)
                        val semester = repo.currentSemester() ?: return@catchingCancellable cursor
                        val tid = if (id != 0L) id else currentTimetableId(repo)
                        val timetable = repo.timetableById(tid) ?: return@catchingCancellable cursor
                        val scheme = repo.schemeFor(timetable)
                        val occ = OccurrenceBuilder.buildForDate(
                            LocalDate.now(), semester, repo.coursesOf(tid), repo.exceptionsOf(tid), scheme
                        )
                        val list = if (kind == NEXT) {
                            val now = WeekMath.nowMinute()
                            listOfNotNull(occ.firstOrNull { it.endMinute > now })
                        } else occ
                        list.forEach { o ->
                            cursor.addRow(
                                arrayOf(
                                    o.courseId, o.name, o.teacher, o.room, o.startSection, o.endSection,
                                    WeekMath.formatMinute(o.startMinute), WeekMath.formatMinute(o.endMinute),
                                    o.dayOfWeek
                                )
                            )
                        }
                        cursor
                    }

                    else -> null
                }
            }.onFailure {
                android.util.Log.e("ScheduleContentProvider", "查询失败 uri=$uri", it)
            }.getOrNull() ?: MatrixCursor(emptyArray())
        }
    }

    private suspend fun currentTimetableId(repo: KexiRepository): Long {
        val semester = repo.currentSemester() ?: return 0L
        return repo.currentTimetable(semester.id)?.id ?: 0L
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.kexi.course"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
