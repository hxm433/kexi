package com.kexi.timetable.data.repo

import androidx.room.withTransaction
import com.kexi.timetable.data.db.AppDatabase
import com.kexi.timetable.data.db.dao.CourseDao
import com.kexi.timetable.data.db.dao.ExceptionDao
import com.kexi.timetable.data.db.dao.ImportDao
import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot

/** 写入与事务：课程、导入批次、清空。所有多步写入保持原有的单事务边界。 */
internal class CourseWriter(
    private val db: AppDatabase,
    private val courseDao: CourseDao,
    private val exceptionDao: ExceptionDao,
    private val importDao: ImportDao,
    private val overlapGuard: OverlapGuard
) {

    /**
     * 一次性保存多门课：插入午休等「课程整体顺延」场景必须原子完成，否则中途失败会留下部分顺延。
     *
     * @param importBatchId 整批归属的导入批次。导入落库必须传 —— 否则 N 门课各自独立提交，
     *   第 K 门失败时前面 K-1 门已进课表，而界面提示「导入失败」：用户以为没导入，
     *   实际课表已经被改了一半。
     */
    suspend fun saveCourses(
        items: List<Pair<Course, List<CourseSlot>>>,
        importBatchId: Long? = null
    ) = db.withTransaction {
        items.forEach { (course, slots) -> saveCourseInternal(course, slots, importBatchId) }
    }

    suspend fun saveCourse(course: Course, slots: List<CourseSlot>): Long = db.withTransaction {
        saveCourseInternal(course, slots)
    }

    /**
     * @param importBatchId 导入批次。**插入时就写进去**，不要事后 `byId` + `update` 补 ——
     *   那会让每门课多两次数据库往返（导入 N 门课 = 3N 次写），而且中间失败会留下
     *   「课已入库但没有批次归属」的半成品，撤销导入时删不掉。
     */
    internal suspend fun saveCourseInternal(
        course: Course,
        slots: List<CourseSlot>,
        importBatchId: Long? = null
    ): Long {
        // ── 强制禁止「同一时段两节课」的唯一可靠位置 ──
        //
        // ViewModel 里也有一道 `ConflictChecker.find` 校验，但那是**调用方**的自觉：
        // 导入、恢复备份、批量顺延等路径都可以绕过它直接调本方法。
        // 用户明确要求「绝对不可以，强制禁止」，所以护栏必须放在这里 ——
        // 这是所有写入 course_time 的路径的必经之地（见 saveCourse / saveCourses /
        // commitImportBatch），放在这里才叫强制。
        //
        // 为什么不是数据库唯一索引：`course_time` 的冲突是**区间重叠**（1-2 节与 2-3 节
        // 在 2 节上重叠），不是字段相等，SQLite 的唯一索引表达不了区间重叠约束。
        // 护栏与插入必须在**同一事务**内：否则护栏通过后、插入前有并发写入插入重叠时段，
        // 事务提交时就会把两节课落到同一格。
        overlapGuard.enforceNoOverlap(course.timetableId, slots, skipCourseId = course.id)

        val courseId = if (course.id == 0L) {
            courseDao.insertCourse(
                if (importBatchId != null) course.toEntity().copy(importBatchId = importBatchId)
                else course.toEntity()
            )
        } else {
            // 更新时必须**保留原有的 createdAt**。
            //
            // course 表的查询是 `ORDER BY createdAt ASC`（Daos.kt:128/132），
            // 而 `Course` 领域模型没有 createdAt 字段，`toEntity()` 会用默认值
            // `System.currentTimeMillis()` —— 也就是说：每编辑一门课，它的 createdAt
            // 就被刷成「现在」，这门课在课表里的位置会跳到所有未编辑课程之后。
            // 用户连续编辑几门课，课表顺序就整体乱掉。
            val existing = courseDao.byId(course.id)
            val entity = course.toEntity().copy(
                createdAt = existing?.createdAt ?: System.currentTimeMillis()
            )
            courseDao.updateCourse(entity)
            course.id
        }
        courseDao.deleteTimesOf(courseId)
        if (slots.isNotEmpty()) {
            courseDao.insertTimes(slots.map { it.toEntity(courseId) })
        }
        return courseId
    }

    suspend fun wipeAll(timetableId: Long) = db.withTransaction {
        courseDao.deleteAllCourses(timetableId)
        exceptionDao.deleteAll(timetableId)
        db.calendarDao().deleteAll(timetableId)
        importDao.deleteAllBatches()
    }

    suspend fun deleteCourse(courseId: Long) {
        courseDao.deleteCourse(courseId)
    }

    // 导入落库（commitImportBatch）的实现留在门面 KexiRepository 中：
    // 其「批次 + 全部课程同一事务」的结构被 ImportAtomicityGuardTest 以源码断言锁住。

    suspend fun undoBatch(batchId: Long) {
        db.withTransaction {
            courseDao.deleteByBatch(batchId)
            importDao.deleteBatch(batchId)
        }
    }

    suspend fun setStarred(courseId: Long, starred: Boolean) =
        courseDao.setStarred(courseId, starred)
}