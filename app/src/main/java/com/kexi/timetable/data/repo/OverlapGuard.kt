package com.kexi.timetable.data.repo

import com.kexi.timetable.data.db.dao.CourseDao
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.schedule.ConflictChecker
import com.kexi.timetable.domain.schedule.CourseWithSlots

/**
 * 冲突护栏：所有写入 course_time 的路径的必经之地。
 *
 * 只在 [CourseWriter.saveCourseInternal] 内部、与插入同一事务中被调用，不对外暴露。
 */
internal class OverlapGuard(private val courseDao: CourseDao) {

    /**
     * 硬性拦截：待写入的时段不得与同一课表内其他课程的任何时段重叠。
     *
     * @param timetableId 课程所属课表
     * @param slots 待写入的时段
     * @param skipCourseId 编辑自己时要排除的课程 id（0 表示新建，不排除任何课）
     * @throws IllegalStateException 有重叠时抛出，调用方（事务）会回滚
     *
     * 用 `IllegalStateException` 而不是自定义异常：它会被 `withTransaction` 捕获并回滚，
     * 同时 `catchingCancellable` 不会吞掉它（不是 CancellationException），
     * 最终由 ViewModel 的 `onFailure` 转成 toast，用户能看到「和 XX 冲突」。
     */
    suspend fun enforceNoOverlap(
        timetableId: Long,
        slots: List<CourseSlot>,
        skipCourseId: Long
    ) {
        if (slots.isEmpty()) return
        // 同一批里自己跟自己重叠也要拦（导入同一门课两个重叠时段）
        for (i in slots.indices) {
            for (j in i + 1 until slots.size) {
                if (ConflictChecker.overlaps(slots[i], slots[j])) {
                    throw IllegalStateException(
                        "同一门课的时段互相重叠（第 ${slots[i].startSection}-${slots[i].endSection} 节 " +
                            "与第 ${slots[j].startSection}-${slots[j].endSection} 节）"
                    )
                }
            }
        }
        val others = courseDao.withTimes(timetableId).map { rel ->
            CourseWithSlots(rel.course.toDomain(), rel.times.map { it.toDomain() })
        }.filter { it.course.id != skipCourseId }
        val hit = ConflictChecker.find(others, slots)
        if (hit != null) {
            throw IllegalStateException(hit.message())
        }
    }
}