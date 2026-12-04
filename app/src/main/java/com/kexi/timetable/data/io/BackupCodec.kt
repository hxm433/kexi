package com.kexi.timetable.data.io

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
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON 备份：学期 / 课表 / 节次方案 / 课程 / 例外日一起打包与还原。
 */
internal object BackupCodec {

    /**
     * 恢复上限。
     *
     * 恢复是覆盖式的：先清空当前库再逐条写。恶意/损坏备份塞进十万门课，
     * 会把主线程拖死、把数据库撑爆。正常学生一学期几十门课，下面的上限留了足够余量。
     */
    object Limits {
        const val MAX_JSON_CHARS = 8_000_000
        const val MAX_SEMESTERS = 20
        const val MAX_TIMETABLES = 100
        const val MAX_SCHEMES = 20
        const val MAX_SCHEME_SLOTS = 100
        const val MAX_COURSES = 2_000
        const val MAX_COURSE_SLOTS = 50
        const val MAX_EXCEPTIONS = 10_000
        const val MAX_EVENTS = 10_000
    }

    fun writeBackup(
        semesters: List<Semester>,
        timetables: List<Timetable>,
        schemes: List<SectionScheme>,
        coursesByTable: Map<Long, List<CourseWithSlots>>,
        exceptions: List<DayException>,
        eventsByTable: Map<Long, List<CalendarEvent>> = emptyMap()
    ): String {
        val root = JSONObject()
        root.put("schemaVersion", 1)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("app", "kexi")

        root.put("semesters", JSONArray().apply {
            semesters.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("name", it.name)
                    put("startEpochDay", it.startEpochDay); put("totalWeeks", it.totalWeeks)
                    put("archived", it.archived)
                })
            }
        })

        root.put("timetables", JSONArray().apply {
            timetables.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("semesterId", it.semesterId); put("name", it.name)
                    put("sortOrder", it.sortOrder); put("schemeId", it.schemeId ?: 0L)
                    // 读的那边有 colorSeed，写这边漏了 —— 恢复后课表配色会回到默认
                    put("colorSeed", it.colorSeed)
                })
            }
        })

        root.put("schemes", JSONArray().apply {
            schemes.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id); put("name", s.name); put("uniform", s.uniform)
                    put("firstStartMinute", s.firstStartMinute)
                    put("sectionMinutes", s.sectionMinutes)
                    put("breakMinutes", s.breakMinutes)
                    put("slotCount", s.slotCount)
                    put("slots", JSONArray().apply {
                        s.effectiveSlots().forEach { sl ->
                            put(JSONObject().apply {
                                put("idx", sl.idx); put("startMinute", sl.startMinute)
                                put("endMinute", sl.endMinute); put("kind", sl.kind); put("label", sl.label)
                            })
                        }
                    })
                })
            }
        })

        root.put("courses", JSONArray().apply {
            coursesByTable.forEach { (tableId, list) ->
                list.forEach { c ->
                    put(JSONObject().apply {
                        put("tableId", tableId)
                        put("name", c.course.name); put("teacher", c.course.teacher)
                        put("room", c.course.room); put("note", c.course.note)
                        put("category", c.course.category); put("credit", c.course.credit.toDouble())
                        put("starred", c.course.starred)
                        // 单门课的自定义颜色：漏了它，恢复后所有自选色都会退回分类色
                        put("colorArgb", c.course.colorArgb)
                        // 单课提醒提前量：null 表示跟随全局，必须写成 null 而不是 0（0 = 准点提醒）
                        put("reminderLead", c.course.reminderLead ?: JSONObject.NULL)
                        put("times", JSONArray().apply {
                            c.slots.forEach { s ->
                                put(JSONObject().apply {
                                    put("dayOfWeek", s.dayOfWeek); put("startSection", s.startSection)
                                    put("endSection", s.endSection); put("weeksMask", s.mask.bits)
                                    put("roomOverride", s.roomOverride ?: JSONObject.NULL)
                                    put("teacherOverride", s.teacherOverride ?: JSONObject.NULL)
                                })
                            }
                        })
                    })
                }
            }
        })

        // 下一节的备份漏了例外日，这里补上
        root.put("exceptions", JSONArray().apply {
            exceptions.forEach {
                put(JSONObject().apply {
                    put("timetableId", it.timetableId); put("dateEpochDay", it.dateEpochDay)
                    put("kind", it.kind)
                    // courseId / courseTimeId **故意不导出**。
                    //
                    // 恢复时 id 全部重新分配（课程、时段都是新 id），这两个字段
                    // 在新库里指向的是完全无关的行。之前导出写了、导入又强制置 null，
                    // 属于「写了但不读」：看备份文件会以为调课关联能恢复，实际不能。
                    // 与其留一个误导性的字段，不如不写 —— 例外日本来就只保留
                    // 「某天、什么类型、落到哪天哪几节」这层信息。
                    //
                    // 调课的落点：漏了这三个，「换到某天某节」的例外日恢复后变成空例外
                    put("targetEpochDay", it.targetEpochDay ?: JSONObject.NULL)
                    put("targetStartSection", it.targetStartSection ?: JSONObject.NULL)
                    put("targetEndSection", it.targetEndSection ?: JSONObject.NULL)
                    put("note", it.note)
                })
            }
        })
        // 日程：恢复会先清空 timetable，外键级联会把日程一起带走 —— 不备份就是净丢
        root.put("events", JSONArray().apply {
            eventsByTable.forEach { (tableId, list) ->
                list.forEach { e ->
                    put(JSONObject().apply {
                        put("tableId", tableId)
                        put("title", e.title); put("location", e.location); put("note", e.note)
                        put("dateEpochDay", e.dateEpochDay)
                        put("startMinute", e.startMinute); put("endMinute", e.endMinute)
                        put("allDay", e.allDay); put("done", e.done)
                    })
                }
            }
        })
        return root.toString(2)
    }

    // ---------------- 还原 ----------------

    /**
     * 解析备份文件。**只解析，不写库** —— 覆盖式恢复必须由调用方先让用户确认。
     *
     * 旧备份缺的字段（teacherOverride / target*）用 opt 兜底，保证老文件也能读。
     */
    fun readBackup(json: String): BackupPayload {
        require(json.length <= Limits.MAX_JSON_CHARS) {
            "备份文件过大（${json.length} 字符，上限 ${Limits.MAX_JSON_CHARS}），已拒绝恢复"
        }
        val root = JSONObject(json)
        val ver = root.optInt("schemaVersion", -1)
        require(ver == 1) { "不支持的备份版本：$ver（本 App 支持 1）" }

        val semesters = array(root, "semesters", Limits.MAX_SEMESTERS).mapObjects { o ->
            Semester(
                id = o.optLong("id"),
                name = o.optString("name", "未命名学期"),
                startEpochDay = o.optLong("startEpochDay"),
                totalWeeks = o.optInt("totalWeeks", 20),
                archived = o.optBoolean("archived", false)
            )
        }

        val timetables = array(root, "timetables", Limits.MAX_TIMETABLES).mapObjects { o ->
            Timetable(
                id = o.optLong("id"),
                semesterId = o.optLong("semesterId"),
                name = o.optString("name", "我的课表"),
                sortOrder = o.optInt("sortOrder", 0),
                schemeId = o.optLong("schemeId", 0L).takeIf { it > 0 },
                colorSeed = o.optInt("colorSeed", 0)
            )
        }

        val schemes = array(root, "schemes", Limits.MAX_SCHEMES).mapObjects { o ->
            val slots = array(o, "slots", Limits.MAX_SCHEME_SLOTS).mapObjects { sl ->
                SectionSlot(
                    idx = sl.optInt("idx"),
                    startMinute = sl.optInt("startMinute"),
                    endMinute = sl.optInt("endMinute"),
                    kind = sl.optInt("kind", 0),
                    label = sl.optText("label").orEmpty()
                )
            }
            SectionScheme(
                id = o.optLong("id"),
                name = o.optString("name", "默认"),
                uniform = o.optBoolean("uniform", true),
                firstStartMinute = o.optInt("firstStartMinute", 8 * 60),
                sectionMinutes = o.optInt("sectionMinutes", 45),
                breakMinutes = o.optInt("breakMinutes", 10),
                slotCount = o.optInt("slotCount", 12),
                slots = slots
            )
        }

        val courses = array(root, "courses", Limits.MAX_COURSES).mapObjects { o ->
            val tableId = o.optLong("tableId")
            val slots = array(o, "times", Limits.MAX_COURSE_SLOTS).mapObjects { t ->
                CourseSlot(
                    dayOfWeek = t.optInt("dayOfWeek", 1),
                    startSection = t.optInt("startSection", 1),
                    endSection = t.optInt("endSection", 1),
                    mask = WeekMask(t.optLong("weeksMask", 0L)),
                    roomOverride = t.optText("roomOverride"),
                    teacherOverride = t.optText("teacherOverride")
                )
            }
            BackupCourse(
                tableId = tableId,
                course = Course(
                    timetableId = tableId,
                    name = o.optString("name", "未命名课程"),
                    teacher = o.optText("teacher").orEmpty(),
                    room = o.optText("room").orEmpty(),
                    note = o.optText("note").orEmpty(),
                    category = o.optInt("category", 0),
                    credit = o.optDouble("credit", 0.0).toFloat(),
                    starred = o.optBoolean("starred", false),
                    colorArgb = o.optInt("colorArgb", 0),
                    // 缺字段 / 显式 null 都表示「跟随全局」；不能读成 0
                    reminderLead = if (o.isNull("reminderLead")) null else o.optInt("reminderLead")
                ),
                slots = slots
            )
        }

        val exceptions = array(root, "exceptions", Limits.MAX_EXCEPTIONS).mapObjects { o ->
            DayException(
                timetableId = o.optLong("timetableId"),
                dateEpochDay = o.optLong("dateEpochDay"),
                kind = o.optInt("kind", 0),
                courseId = null,      // 课程 id 恢复后会变，关联断开
                courseTimeId = null,
                targetEpochDay = o.optLong("targetEpochDay", -1L).takeIf { it > 0 },
                targetStartSection = o.optInt("targetStartSection", -1).takeIf { it > 0 },
                targetEndSection = o.optInt("targetEndSection", -1).takeIf { it > 0 },
                note = o.optText("note").orEmpty()
            )
        }

        val events = array(root, "events", Limits.MAX_EVENTS).mapObjects { o ->
            val tableId = o.optLong("tableId")
            BackupEvent(
                tableId = tableId,
                event = CalendarEvent(
                    timetableId = tableId,
                    title = o.optText("title").orEmpty(),
                    location = o.optText("location").orEmpty(),
                    note = o.optText("note").orEmpty(),
                    dateEpochDay = o.optLong("dateEpochDay"),
                    startMinute = o.optInt("startMinute"),
                    endMinute = o.optInt("endMinute"),
                    allDay = o.optBoolean("allDay", false),
                    done = o.optBoolean("done", false)
                )
            )
        }

        return BackupPayload(semesters, timetables, schemes, courses, exceptions, events)
    }

    /**
     * 读可选字符串：**空、纯空格、字面量 `"null"` 一律归为 null**。
     *
     * 注意这里的事实边界（曾写错过一次，实测更正）：
     * `optString(key)` 与 `optString(key, "")` 对 `JSONObject.NULL` **都返回空串**，
     * 并不会产出字符串 `"null"`。真正需要防的是两种情况：
     * 1. 备份文件里**存的就是字符串 `"null"`**（旧版本导出、或第三方工具生成）；
     * 2. 用户填了纯空格，视觉上等于空白但 `isBlank` 之外无人处理。
     * 这两类都会让「教师/教室/备注」框里显示一个看似有值的脏内容。
     */
    private fun JSONObject.optText(key: String): String? {
        if (isNull(key)) return null
        val v = optString(key, "")
        return v.takeIf { it.isNotBlank() && it != "null" }
    }

    /**
     * 取数组并校验条数上限。
     *
     * 必须在 `mapObjects` 之前检查：先构造几千个对象再拒绝，等于把 DoS 做了一半。
     */
    private fun array(o: JSONObject, key: String, max: Int): List<JSONObject> {
        val arr = o.optJSONArray(key) ?: return emptyList()
        require(arr.length() <= max) {
            "备份里的 $key 条目过多（${arr.length()}，上限 $max）"
        }
        return arr.orEmpty()
    }

    private fun JSONArray?.orEmpty(): List<JSONObject> {
        if (this == null) return emptyList()
        val out = ArrayList<JSONObject>(length())
        for (i in 0 until length()) optJSONObject(i)?.let { out += it }
        return out
    }

    private inline fun <T> List<JSONObject>.mapObjects(f: (JSONObject) -> T): List<T> = map(f)
}
