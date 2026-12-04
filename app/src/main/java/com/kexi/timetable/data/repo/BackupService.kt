package com.kexi.timetable.data.repo

import androidx.room.withTransaction
import com.kexi.timetable.data.db.AppDatabase
import com.kexi.timetable.data.db.entity.CalendarEventEntity
import com.kexi.timetable.data.db.entity.TimetableEntity
import com.kexi.timetable.data.io.BackupPayload
import com.kexi.timetable.data.io.RestoreResult
import com.kexi.timetable.data.prefs.SettingsStore
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.schedule.ConflictChecker

/** 备份恢复：覆盖式重建整个库，事务边界与设置指针的写入顺序原样保留。 */
internal class BackupService(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore
) {
    private val semesterDao = db.semesterDao()
    private val timetableDao = db.timetableDao()
    private val sectionDao = db.sectionDao()
    private val courseDao = db.courseDao()
    private val exceptionDao = db.exceptionDao()
    private val importDao = db.importDao()

    /**
     * 从备份**覆盖式**恢复：先清空整个库，再按备份重建。
     *
     * 这是危险操作，调用方必须先让用户确认。id 会重新分配，所以要用映射表
     * 把「旧学期 → 新学期」「旧课表 → 新课表」「旧节次方案 → 新方案」串起来。
     *
     * 事务边界：数据库写入全部在 `withTransaction` 内原子完成；
     * DataStore 的「当前学期/课表」指针在事务**提交后**才写，两者不能混在一个事务里
     * （DataStore 的回滚不受 Room 管，混写会造成「设置了指针但数据没了」）。
     */
    suspend fun restoreBackup(payload: BackupPayload):
        RestoreResult = db.withTransaction {
        // ① 清空（先删子表，避免外键约束顺序问题）
        exceptionDao.deleteAllRows()
        courseDao.deleteAllRows()
        db.calendarDao().deleteAllRows()
        timetableDao.deleteAllRows()
        semesterDao.deleteAll()
        sectionDao.deleteAllSlots()
        sectionDao.deleteAllSchemes()
        // 导入批次也必须一起清掉。
        //
        // 批次表不挂外键，所以「删课程」不会带走它，必须显式删。
        // 漏了它的后果：恢复后旧批次仍在，其 courseCount 记的是恢复前的门数，
        // 而课程已被全新 id 重建（新课程 importBatchId 为 null）。
        // 用户点「撤销导入」时 deleteByBatch 匹配 0 行、批次记录却被删掉 ——
        // 界面提示撤销成功，实际一门课都没删。wipeAll 里是有这一句的，此处对齐。
        importDao.deleteAllBatches()

        // ② 节次方案
        val schemeMap = HashMap<Long, Long>()
        payload.schemes.forEach { sc ->
            val nid = sectionDao.insertScheme(sc.copy(id = 0).toEntity())
            sectionDao.replaceSlots(nid, sc.effectiveSlots().map { it.toEntity(nid) })
            schemeMap[sc.id] = nid
        }

        // ③ 学期
        val semMap = HashMap<Long, Long>()
        payload.semesters.forEach { sem ->
            semMap[sem.id] = semesterDao.insert(sem.copy(id = 0).toEntity())
        }

        // ④ 课表
        val ttMap = HashMap<Long, Long>()
        payload.timetables.forEach { tt ->
            val sid = semMap[tt.semesterId] ?: return@forEach
            ttMap[tt.id] = timetableDao.insert(
                TimetableEntity(
                    semesterId = sid,
                    name = tt.name,
                    sortOrder = tt.sortOrder,
                    schemeId = tt.schemeId?.let { schemeMap[it] },
                    colorSeed = tt.colorSeed
                )
            )
        }

        // ⑤ 课程 + 时段
        //
        // **恢复时清洗重叠**，而不是拒绝整个备份。
        //
        // 旧版本的备份（或第三方工具生成的）里可能就带着重叠时段 ——
        // 那种数据在旧版能存进去，正是因为当时没有这道护栏。
        // 如果这里也硬拒绝，用户会「备份恢复不了」，比多两个重叠块严重得多。
        // 所以策略是：保留先出现的那个时段，丢弃后续重叠的，并把丢弃数报给用户。
        var slotCount = 0
        var droppedSlots = 0
        // 本课表内已接受的时段，按 timetableId 分组
        val acceptedByTable = HashMap<Long, ArrayList<CourseSlot>>()
        payload.courses.forEach { bc ->
            val tid = ttMap[bc.tableId] ?: return@forEach
            val cid = courseDao.insertCourse(bc.course.copy(id = 0, timetableId = tid).toEntity())
            if (bc.slots.isNotEmpty()) {
                val accepted = acceptedByTable.getOrPut(tid) { ArrayList() }
                val keep = ArrayList<CourseSlot>(bc.slots.size)
                bc.slots.forEach { slot ->
                    // 与同课表已接受的任一时段重叠 → 丢弃
                    if (accepted.any { ConflictChecker.overlaps(it, slot) }) {
                        droppedSlots++
                    } else {
                        accepted += slot
                        keep += slot
                    }
                }
                if (keep.isNotEmpty()) {
                    courseDao.insertTimes(keep.map { it.copy(id = 0, courseId = cid).toEntity(cid) })
                    slotCount += keep.size
                }
            }
        }

        // ⑥ 例外日（课程关联已断开，只保留「停课 / 调课到某天」的日期信息）
        payload.exceptions.forEach { ex ->
            val tid = ttMap[ex.timetableId] ?: return@forEach
            exceptionDao.insert(ex.copy(id = 0, timetableId = tid).toEntity())
        }

        // ⑦ 日程（挂课表，换成分到的新 id）
        var eventCount = 0
        payload.events.forEach { be ->
            val tid = ttMap[be.tableId] ?: return@forEach
            db.calendarDao().insert(
                CalendarEventEntity(
                    timetableId = tid,
                    title = be.event.title, location = be.event.location, note = be.event.note,
                    dateEpochDay = be.event.dateEpochDay,
                    startMinute = be.event.startMinute, endMinute = be.event.endMinute,
                    allDay = be.event.allDay, done = be.event.done
                )
            )
            eventCount++
        }

        // ⑧ 当前学期/课表不再在这里写。
        //
        // DataStore 的 edit{} 是**独立于 Room 的事务**，写在 withTransaction 里
        // 并不能被一起回滚：一旦事务在写设置之后失败，库里学期已经全没了，
        // 而设置仍指向一个不存在的 id。currentSemester() 有 all.first() 兜底，
        // 所以不会崩，但用户会被静默切到别的学期 —— 这种「回滚不彻底」比直接失败更难查。
        // 正确做法：事务只返回新 id，提交成功后再写设置（见函数末尾）。

        Triple(
            RestoreResult(
                semesters = semMap.size,
                timetables = ttMap.size,
                courses = payload.courses.count { it.tableId in ttMap },
                slots = slotCount,
                events = eventCount,
                droppedSlots = droppedSlots
            ),
            semMap.values.firstOrNull(),
            ttMap.values.firstOrNull()
        )
    }.let { (result, newSemesterId, newTimetableId) ->
        // 到这里 Room 事务已提交成功，再写 DataStore。
        // 顺序反了就又回到「设置先落、数据后滚」的老问题。
        newSemesterId?.let { settingsStore.setCurrentSemester(it) }
        newTimetableId?.let { settingsStore.setCurrentTimetable(it) }
        result
    }
}