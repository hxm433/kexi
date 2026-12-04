package com.kexi.timetable.data

import com.kexi.timetable.data.io.BackupCodec
import com.kexi.timetable.data.io.BackupCourse
import com.kexi.timetable.data.io.BackupEvent
import com.kexi.timetable.data.io.BackupPayload
import com.kexi.timetable.domain.model.CalendarEvent
import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.SectionSlot
import com.kexi.timetable.domain.model.Semester
import com.kexi.timetable.domain.model.Timetable
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 备份的「写出去 → 读回来」必须一模一样。
 *
 * 这条链最怕静默丢数据：用户点了备份、以为安全，恢复时少了半门课。
 * 所以这里做完整往返比对，并且覆盖两种历史坑：
 * - `JSONObject.optString` 把 null 读成字符串 `"null"`
 * - 旧版本备份缺字段
 */
class BackupCodecTest {

    private val semester = Semester(
        id = 1, name = "2026 秋", startEpochDay = 20745, totalWeeks = 20, archived = false
    )
    private val timetable = Timetable(
        id = 7, semesterId = 1, name = "我的课表", sortOrder = 0, schemeId = 3, colorSeed = 2
    )
    private val scheme = SectionScheme(
        id = 3, name = "默认", uniform = true, firstStartMinute = 480,
        sectionMinutes = 45, breakMinutes = 10, slotCount = 12,
        slots = listOf(SectionSlot(idx = 1, startMinute = 480, endMinute = 525, kind = 0, label = "一节"))
    )
    private val course = Course(
        id = 11, timetableId = 7, name = "高等数学", teacher = "张伟", room = "教三201",
        note = "带计算器", category = 0, credit = 4.0f, starred = true, colorArgb = 0xFF7C6CF0.toInt(),
        reminderLead = 15
    )
    private val slot = CourseSlot(
        id = 21, courseId = 11, dayOfWeek = 1, startSection = 1, endSection = 2,
        mask = WeekMask.of(1, 2, 3, 4, 5, 6, 7, 8),
        roomOverride = "教三305", teacherOverride = "李娜"
    )
    private val exception = DayException(
        timetableId = 7, dateEpochDay = 20750, kind = DayException.KIND_MOVE,
        courseId = 11, courseTimeId = 21,
        targetEpochDay = 20752, targetStartSection = 5, targetEndSection = 6, note = "换教室"
    )
    private val event = CalendarEvent(
        id = 31, timetableId = 7, title = "交作业", location = "教三 1F", note = "截止 18:00",
        dateEpochDay = 20751, startMinute = 18 * 60, endMinute = 19 * 60, allDay = false, done = true
    )

    private fun payload() = BackupPayload(
        semesters = listOf(semester),
        timetables = listOf(timetable),
        schemes = listOf(scheme),
        courses = listOf(BackupCourse(tableId = 7, course = course, slots = listOf(slot))),
        exceptions = listOf(exception),
        events = listOf(BackupEvent(tableId = 7, event = event))
    )

    @Test
    fun `往返不丢字段`() {
        val json = BackupCodec.writeBackup(
            semesters = listOf(semester),
            timetables = listOf(timetable),
            schemes = listOf(scheme),
            coursesByTable = mapOf(7L to listOf(CourseWithSlots(course, listOf(slot)))),
            exceptions = listOf(exception),
            eventsByTable = mapOf(7L to listOf(event))
        )
        val back = BackupCodec.readBackup(json)

        assertEquals(1, back.semesters.size)
        assertEquals(semester, back.semesters[0])
        assertEquals(1, back.timetables.size)
        assertEquals("我的课表", back.timetables[0].name)
        assertEquals(3L, back.timetables[0].schemeId)
        assertEquals(2, back.timetables[0].colorSeed)

        assertEquals(1, back.schemes.size)
        assertEquals(3L, back.schemes[0].id)
        assertEquals(1, back.schemes[0].slots.size)
        assertEquals(480, back.schemes[0].slots[0].startMinute)

        assertEquals(1, back.courses.size)
        val bc = back.courses[0]
        assertEquals(7L, bc.tableId)
        assertEquals("高等数学", bc.course.name)
        assertEquals("张伟", bc.course.teacher)
        assertEquals("教三201", bc.course.room)
        assertEquals("带计算器", bc.course.note)
        assertEquals(4.0f, bc.course.credit, 0.001f)
        assertTrue(bc.course.starred)
        assertEquals(0xFF7C6CF0.toInt(), bc.course.colorArgb)
        assertEquals(15, bc.course.reminderLead)

        val s = bc.slots[0]
        assertEquals(1, s.dayOfWeek)
        assertEquals(WeekMask.of(1, 2, 3, 4, 5, 6, 7, 8), s.mask)
        assertEquals("教三305", s.roomOverride)
        assertEquals("李娜", s.teacherOverride)

        assertEquals(1, back.exceptions.size)
        val ex = back.exceptions[0]
        assertEquals(DayException.KIND_MOVE, ex.kind)
        assertEquals(20752L, ex.targetEpochDay)
        assertEquals(5, ex.targetStartSection)
        assertEquals(6, ex.targetEndSection)
        assertEquals("换教室", ex.note)

        assertEquals(1, back.events.size)
        val ev = back.events[0].event
        assertEquals(7L, back.events[0].tableId)
        assertEquals("交作业", ev.title)
        assertEquals("教三 1F", ev.location)
        assertEquals("截止 18:00", ev.note)
        assertEquals(20751L, ev.dateEpochDay)
        assertEquals(18 * 60, ev.startMinute)
        assertEquals(19 * 60, ev.endMinute)
        assertTrue(ev.done)
    }

    /**
     * 没有 override 的时段，恢复后必须是 **null**，不能是字符串 `"null"`。
     * 旧实现用 `optString` 读，会让课表上每门课都显示 `@null null`。
     */
    @Test
    fun `空 override 恢复成 null 而不是字符串 null`() {
        val plainSlot = slot.copy(roomOverride = null, teacherOverride = null)
        val json = BackupCodec.writeBackup(
            semesters = listOf(semester),
            timetables = listOf(timetable),
            schemes = listOf(scheme),
            coursesByTable = mapOf(7L to listOf(CourseWithSlots(course.copy(note = ""), listOf(plainSlot)))),
            exceptions = emptyList()
        )
        val back = BackupCodec.readBackup(json)
        val s = back.courses[0].slots[0]
        assertNull(s.roomOverride)
        assertNull(s.teacherOverride)
        assertEquals("", back.courses[0].course.note)
    }

    @Test
    fun `版本号不对要报错而不是静默恢复`() {
        val bad = """{"schemaVersion": 99, "semesters": []}"""
        val err = runCatching { BackupCodec.readBackup(bad) }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("99"))
    }

    @Test
    fun `空备份被识别为 isEmpty`() {
        val json = BackupCodec.writeBackup(
            semesters = emptyList(), timetables = emptyList(), schemes = emptyList(),
            coursesByTable = emptyMap(), exceptions = emptyList()
        )
        assertTrue(BackupCodec.readBackup(json).isEmpty)
    }

    @Test
    fun `备份超过字符上限直接拒绝`() {
        val huge = "x".repeat(BackupCodec.Limits.MAX_JSON_CHARS + 1)
        val err = runCatching { BackupCodec.readBackup(huge) }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("过大"))
    }

    @Test
    fun `课程条数超过上限要拒绝`() {
        val rows = (1..BackupCodec.Limits.MAX_COURSES + 1).joinToString(",") {
            """{"tableId":1,"name":"课程$it","times":[]}"""
        }
        val json = """{"schemaVersion":1,"courses":[$rows]}"""
        val err = runCatching { BackupCodec.readBackup(json) }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("courses"))
        assertTrue(err.message!!.contains("上限"))
    }

    @Test
    fun `单门课时间段超过上限要拒绝`() {
        val times = (1..BackupCodec.Limits.MAX_COURSE_SLOTS + 1).joinToString(",") {
            """{"dayOfWeek":1,"startSection":1,"endSection":2}"""
        }
        val json = """{"schemaVersion":1,"courses":[{"tableId":1,"name":"课程","times":[$times]}]}"""
        val err = runCatching { BackupCodec.readBackup(json) }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("times"))
    }

    @Test
    fun `旧备份缺字段也能读`() {
        // 模拟早期版本：没有 teacherOverride、没有 target*
        val legacy = """
            {"schemaVersion":1,
             "semesters":[{"id":1,"name":"旧学期","startEpochDay":20745,"totalWeeks":18}],
             "timetables":[{"id":2,"semesterId":1,"name":"旧课表"}],
             "schemes":[],
             "courses":[{"tableId":2,"name":"旧课程","teacher":"老王","room":"A101",
                         "times":[{"dayOfWeek":3,"startSection":1,"endSection":2,"weeksMask":3}]}],
             "exceptions":[]}
        """.trimIndent()
        val back = BackupCodec.readBackup(legacy)
        assertEquals("旧学期", back.semesters[0].name)
        assertEquals(18, back.semesters[0].totalWeeks)
        assertEquals("旧课表", back.timetables[0].name)
        assertEquals("旧课程", back.courses[0].course.name)
        assertNull(back.courses[0].slots[0].roomOverride)
        assertEquals(WeekMask.of(1, 2), back.courses[0].slots[0].mask)
        // 老备份里没有这两个字段：必须是 null / 空，不能变成 0 或字符串 "null"
        assertNull(back.courses[0].course.reminderLead)
        assertTrue(back.events.isEmpty())
    }
}
