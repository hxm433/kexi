package com.kexi.timetable.data.io

import java.time.format.DateTimeFormatter
import java.time.LocalDateTime
import java.time.LocalTime
import com.kexi.timetable.domain.model.CalendarEvent
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.model.Timetable
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekMath

/**
 * **导出**门面（CSV / ICS / JSON 备份）。
 *
 * 导入已经整体迁到 `com.kexi.timetable.importer`，这里只剩写出去的部分 ——
 * 导出和导入是两件事：导出只有一种正确结果，导入要处理一堆脏输入，不该共用一个门面。
 */
object ScheduleIo {

    // ---------------- CSV ----------------

    fun writeCsv(courses: List<CourseWithSlots>): String {
        val sb = StringBuilder("课程名称,星期,开始节数,结束节数,老师,地点,周数\n")
        for (c in courses) {
            for (s in c.slots) {
                sb.append(csvEscape(c.course.name)).append(',')
                    .append(s.dayOfWeek).append(',')
                    .append(s.startSection).append(',')
                    .append(s.endSection).append(',')
                    .append(csvEscape(s.teacherOverride ?: c.course.teacher)).append(',')
                    .append(csvEscape(s.roomOverride ?: c.course.room)).append(',')
                    .append(s.mask.display()).append('\n')
            }
        }
        return sb.toString()
    }

    private fun csvEscape(v: String): String =
        if (v.contains(',') || v.contains('"') || v.contains('\n')) "\"" + v.replace("\"", "\"\"") + "\"" else v

    // ---------------- ICS ----------------

    fun writeIcs(
        semester: Semester,
        courses: List<CourseWithSlots>,
        scheme: SectionScheme
    ): String {
        val sb = StringBuilder()
        sb.append("BEGIN:VCALENDAR\r\n")
        sb.append("VERSION:2.0\r\n")
        sb.append("PRODID:-//Kexi//课隙课表导出//CN\r\n")
        sb.append("CALSCALE:GREGORIAN\r\n")
        val fmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        val stamp = LocalDateTime.now().format(fmt)

        courses.forEachIndexed { ci, c ->
            c.slots.forEachIndexed { si, s ->
                s.mask.ranges().forEachIndexed { ri, range ->
                    val date = WeekMath.dateOf(range.first, s.dayOfWeek, semester.startEpochDay)
                    val start = date.atTime(minutesToTime(scheme.startMinuteOf(s.startSection)))
                    val end = date.atTime(minutesToTime(scheme.endMinuteOf(s.endSection)))
                    val count = range.last - range.first + 1
                    sb.append("BEGIN:VEVENT\r\n")
                    sb.append("UID:kexi-$ci-$si-$ri@kexi.timetable\r\n")
                    sb.append("DTSTAMP:").append(stamp).append("\r\n")
                    sb.append("DTSTART:").append(start.format(fmt)).append("\r\n")
                    sb.append("DTEND:").append(end.format(fmt)).append("\r\n")
                    sb.append("SUMMARY:").append(escapeIcs(c.course.name)).append("\r\n")
                    if (c.course.room.isNotBlank()) {
                        sb.append("LOCATION:").append(escapeIcs(c.course.room)).append("\r\n")
                    }
                    sb.append("DESCRIPTION:").append(
                        escapeIcs(
                            listOfNotNull(
                                c.course.teacher.takeIf { it.isNotBlank() },
                                "周次 " + s.mask.display()
                            ).joinToString(" · ")
                        )
                    ).append("\r\n")
                    if (count > 1) sb.append("RRULE:FREQ=WEEKLY;COUNT=").append(count).append("\r\n")
                    sb.append("END:VEVENT\r\n")
                }
            }
        }
        sb.append("END:VCALENDAR\r\n")
        // 逐行折叠长行（ICS 规定 75 字节）。
        //
        // 按 CRLF 精确切分。**不能用 `lineSequence()`**：它把 `\n` 也当分隔符，
        // 而 `foldIcsLine` 内部的续行判断依赖「一行就是一条 ICS 属性」，
        // 误切会改变折叠结果。这里与原实现同样只认 `\r\n`。
        return sb.split("\r\n").joinToString("\r\n") { foldIcsLine(it) }
    }

    private fun escapeIcs(v: String): String = v
        .replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
        .replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n")

    /** ICS 规范要求每行不超过 75 字节；续行以单个空格开头。中文按字节切，避免截半个 UTF-8 字符。 */
    private fun foldIcsLine(line: String): String {
        val bytes = line.toByteArray(Charsets.UTF_8)
        if (bytes.size <= 75) return line
        val out = StringBuilder()
        var offset = 0
        var first = true
        while (offset < bytes.size) {
            val budget = if (first) 75 else 74
            var end = minOf(offset + budget, bytes.size)
            // 回退到UTF-8字符边界：续字节以 10xxxxxx 开头
            while (end < bytes.size && (bytes[end].toInt() and 0xC0) == 0x80) end--
            if (end == offset) end = minOf(offset + budget, bytes.size)
            if (!first) out.append(' ')
            out.append(String(bytes, offset, end, Charsets.UTF_8))
            offset = end
            first = false
        }
        return out.toString()
    }

    private fun minutesToTime(m: Int): LocalTime =
        LocalTime.of((m / 60).coerceIn(0, 23), (m % 60).coerceIn(0, 59))

    // ---------------- JSON 备份 ----------------

    fun writeBackup(
        semesters: List<Semester>,
        timetables: List<Timetable>,
        schemes: List<SectionScheme>,
        coursesByTable: Map<Long, List<CourseWithSlots>>,
        exceptions: List<DayException>,
        eventsByTable: Map<Long, List<CalendarEvent>> = emptyMap()
    ): String = BackupCodec.writeBackup(semesters, timetables, schemes, coursesByTable, exceptions, eventsByTable)

    /** 解析备份文件（只解析，不落库）。 */
    fun readBackup(json: String): BackupPayload = BackupCodec.readBackup(json)
}
