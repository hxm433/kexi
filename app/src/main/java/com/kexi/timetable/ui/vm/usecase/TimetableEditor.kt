package com.kexi.timetable.ui.vm.usecase

import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.domain.model.Course
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.schedule.ConflictChecker
import com.kexi.timetable.ui.vm.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 课程编辑：保存 / 删除 / 星标 / 整门课挪到空档，以及拖动与拉伸的落库。
 *
 * 只通过 [stateProvider] 读取当前状态，不反向持有 ViewModel，
 * 因此可以被 MainViewModel 之外的场景（测试、批量操作）复用。
 */
internal class TimetableEditor(
    private val repo: KexiRepository,
    private val uiScope: CoroutineScope,
    private val stateProvider: () -> AppState,
    private val onToast: (String?) -> Unit,
    private val syncSideEffects: () -> Unit
) {

    fun saveCourse(
        editingId: Long,
        name: String,
        teacher: String,
        room: String,
        note: String,
        category: Int,
        colorArgb: Int,
        credit: Float,
        slots: List<CourseSlot>,
        onDone: (Boolean, String) -> Unit
    ) {
        val s = stateProvider()
        val timetable = s.timetable
        if (timetable == null) { onDone(false, "✗ 还没有课表，请先新建学期"); return }
        if (name.isBlank()) { onDone(false, "✗ 课程名不能为空"); return }
        if (slots.isEmpty()) { onDone(false, "✗ 至少要有一个时段"); return }

        ConflictChecker.find(s.courses, slots, skipCourseId = editingId)?.let {
            onDone(false, it.message())
            return
        }

        uiScope.launch {
            catchingCancellable {
                repo.saveCourse(
                    Course(
                        id = editingId,
                        timetableId = timetable.id,
                        name = name.trim(),
                        teacher = teacher.trim(),
                        room = room.trim(),
                        note = note.trim(),
                        category = category,
                        colorArgb = colorArgb,
                        credit = credit
                    ),
                    slots
                )
            }.onSuccess {
                syncSideEffects()
                onDone(true, "✓ 已保存「$name」")
            }.onFailure { onDone(false, "✗ 保存失败：${it.message}") }
        }
    }

    /**
     * 把整门课挪到最近的空档（同一天往后优先）。
     *
     * 冲突检测原来只会「提示失败」，用户得自己一格一格试 —— 这里直接给出落点。
     */
    fun shiftCourseToFree(courseId: Long) {
        val s = stateProvider()
        val item = s.courses.firstOrNull { it.course.id == courseId } ?: return
        val maxSection = s.sectionCount()
        val shift = ConflictChecker.findFreeShift(s.courses, item.slots, maxSection, courseId)
        if (shift == null) {
            onToast("⚠ 整周都排不下，先删掉一些课再试")
            return
        }
        val (dayDelta, secDelta) = shift
        val moved = item.slots.map {
            it.copy(
                dayOfWeek = it.dayOfWeek + dayDelta,
                startSection = it.startSection + secDelta,
                endSection = it.endSection + secDelta
            )
        }
        uiScope.launch {
            catchingCancellable { repo.saveCourse(item.course, moved.map { it.copy(id = 0) }) }
                .onSuccess {
                    syncSideEffects()
                    val where = if (dayDelta == 0 && secDelta == 0) "当前位置就不冲突"
                    else buildString {
                        if (secDelta > 0) append("往后挪 $secDelta 节")
                        if (dayDelta > 0) {
                            if (secDelta > 0) append(" · ")
                            append("再挪 $dayDelta 天")
                        }
                    }
                    onToast("✓ $where")
                }
                .onFailure { onToast("✗ 保存失败：${it.message}") }
        }
    }

    fun deleteCourse(id: Long) {
        uiScope.launch {
            repo.deleteCourse(id)
            // 必须在删除之后重排，否则删掉的那门课仍会被排进提醒
            syncSideEffects()
            onToast("✓ 已删除课程")
        }
    }

    fun toggleStar(course: Course) {
        uiScope.launch { repo.setStarred(course.id, !course.starred) }
    }

    // ---------- 拖动调课 / 拉伸 ----------

    /** 长按拖动：换星期 / 换节次（连堂块整体移动）。冲突或越界则拒绝。 */
    /**
     * 拖动整块：按「星期 + 节次区间」反查这一段的所有时段，不依赖调用方传 id。
     *
     * 之前传的是 `slotIds`，而每次保存都会重插时段（id 全变），
     * 只要有一次保存发生在手势开始之后，传进来的 id 就全过期 → 过滤为空 → 静默失败 → 块弹回。
     */
    fun moveBlock(courseId: Long, day: Int, start: Int, end: Int, dayDelta: Int, secDelta: Int) {
        val span = end - start
        applyBlockEdit(
            courseId, day, start, end,
            newDay = day + dayDelta,
            newStart = start + secDelta,
            newEnd = start + secDelta + span,
            successMsg = "✓ 已移动"
        )
    }

    /** 拖下边缘拉伸：结束节次变了，开始不变。 */
    fun resizeBlock(courseId: Long, day: Int, start: Int, end: Int, newEnd: Int) {
        applyBlockEdit(
            courseId, day, start, end,
            newDay = day,
            newStart = start,
            newEnd = newEnd,
            successMsg = "✓ 已调整节次"
        )
    }

    /**
     * 移动 / 拉伸的统一实现：**按周判断冲突，只动不冲突的周**。
     *
     * 例：周二 3-4 节 1-16 周，拖到周三 3-4 节，而周三 3-4 已被另一门课占了偶数周，
     * 那么只把奇数周挪过去，偶数周留在周二 —— 而不是整块拒绝。
     */
    private fun applyBlockEdit(
        courseId: Long,
        day: Int,
        start: Int,
        end: Int,
        newDay: Int,
        newStart: Int,
        newEnd: Int,
        successMsg: String
    ) {
        val s = stateProvider()
        val item = s.courses.firstOrNull { it.course.id == courseId } ?: return
        val block = item.slots.filter {
            it.dayOfWeek == day && it.startSection >= start && it.endSection <= end
        }
        if (block.isEmpty()) {
            onToast("⚠ 这段课程已经变了，请再拖一次")
            return
        }

        val last = s.sectionCount()
        if (newDay !in 1..7 || newStart < 1 || newEnd > last || newEnd < newStart) {
            onToast("✗ 超出范围（共 $last 节）")
            return
        }

        val blocked = ConflictChecker.blockedWeeks(s.courses, newDay, newStart, newEnd, courseId)
        val blockIds = block.map { it.id }.toSet()

        val out = ArrayList<CourseSlot>(item.slots.size + 1)
        var movedWeeks = 0
        var keptWeeks = 0
        for (slot in item.slots) {
            if (slot.id !in blockIds) {
                out += slot
                continue
            }
            val stay = slot.mask and blocked
            val go = slot.mask minus blocked
            if (!go.isEmpty()) {
                out += slot.copy(
                    dayOfWeek = newDay,
                    startSection = newStart,
                    endSection = newEnd,
                    mask = go
                )
                movedWeeks += go.count()
            }
            if (!stay.isEmpty()) {
                out += slot.copy(mask = stay)
                keptWeeks += stay.count()
            }
        }

        if (movedWeeks == 0) {
            onToast("⚠ 目标时段有冲突（${blocked.display()} 周），没有移动")
            return
        }

        uiScope.launch {
            catchingCancellable { repo.saveCourse(item.course, out.map { it.copy(id = 0) }) }
                .onSuccess {
                    syncSideEffects()
                    onToast(
                        if (keptWeeks > 0) {
                            "$successMsg（${blocked.display()} 周有冲突，已保留原时间）"
                        } else successMsg
                    )
                }
                .onFailure { onToast("✗ 保存失败：${it.message}") }
        }
    }
}