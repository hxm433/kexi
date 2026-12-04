package com.kexi.timetable.ui.schedule

import kotlin.math.roundToInt
import com.kexi.timetable.domain.model.DayException
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekMask

/**
 * 课表格子上要画的一块：可能是多个连续节次合并出来的连堂课。
 *
 * 纯数据，不含 Compose —— 便于单测，也便于一次性算完整周。
 */
data class Block(
    val courseId: Long,
    val slotIds: List<Long>,
    val name: String,
    val room: String,
    val teacher: String,
    val start: Int,
    val end: Int,
    val category: Int,
    /** 0 = 跟随分类色；非 0 是用户给这门课单独选的颜色 */
    val colorArgb: Int = 0,
    val mask: WeekMask = WeekMask.NONE
) {
    val span: Int get() = end - start + 1
    /** 显示的周次：由 mask 算出来，不再单独存一份字符串（避免两处不一致）。 */
    val weeks: String get() = mask.display()
}

/** 拖动中的目标格：画虚线框提示「会吸到这里」。 */
data class HoverTarget(val day: Int, val start: Int, val end: Int)

/**
 * 一整周的结果：本周生效的块 / 非本周（灰块）的块，都按星期索引好。
 *
 * 之前是「每个格子各算一次」，7 天 × 2 类 = 14 次全表扫描，而且每次都要
 * `courses.firstOrNull` 找归属课程，退化成 O(n²)。现在一次算完，顺带建了 id 索引。
 */
data class WeekBlocks(
    val current: Map<Int, List<Block>>,
    val other: Map<Int, List<Block>>
) {
    fun of(day: Int, ghost: Boolean): List<Block> =
        (if (ghost) other else current)[day].orEmpty()
}

/** 把位移换算成「跳几列 / 几节」，拖动跟手和虚线框都用它。 */
fun snappedDelta(dx: Float, dy: Float, colW: Float, cellPx: Float): Pair<Int, Int> =
    (if (colW > 0f) (dx / colW).roundToInt() else 0) to
        (if (cellPx > 0f) (dy / cellPx).roundToInt() else 0)

/**
 * 某一周内生效的例外日，按「对渲染的影响」归一化后的结果。
 *
 * 周视图是按周铺开的，而例外日是按**具体日期**记录的。所以渲染前必须先把
 * 日期换算成「这周的第几天」，再折算成三种效果：
 *  - 停课：某些 (day, 节次) 不能画原课；
 *  - 调出：原位置的课不画（已在停课里），目标位置的课要补画；
 *  - 补入 / 调入：目标位置要补画。
 *
 * 这个结构不含 Compose，纯数据，便于单测。
 */
data class WeekExceptions(
    /** 本周被取消的原课时段：`(day, 时段 id)`。整门课取消时用 `(day, -courseId)`。 */
    val cancelledSlotKeys: Set<Long>,
    val cancelledCourseKeys: Set<Long>,
    /** 本周被整天停掉的日子（1..7）。 */
    val cancelledDays: Set<Int>,
    /** 本周要额外补画的块：day → 块列表。 */
    val added: Map<Int, List<AddedBlock>>
) {
    /** 补画用的一块：补画后与本周块一起渲染。 */
    data class AddedBlock(
        val courseId: Long,
        val name: String,
        val room: String,
        val teacher: String,
        val start: Int,
        val end: Int,
        val category: Int,
        val colorArgb: Int
    )

    val isEmpty: Boolean
        get() = cancelledSlotKeys.isEmpty() && cancelledCourseKeys.isEmpty() &&
            cancelledDays.isEmpty() && added.isEmpty()

    companion object {
        val NONE = WeekExceptions(emptySet(), emptySet(), emptySet(), emptyMap())
    }
}

/**
 * 把「按日期记录的例外」折算成「某一周内的渲染影响」。
 *
 * @param week 目标周（1 起）
 * @param semesterStartEpochDay 学期第一周的周一
 * @param totalWeeks 总周数
 */
fun weekExceptions(
    exceptions: List<DayException>,
    courses: List<CourseWithSlots>,
    week: Int,
    semesterStartEpochDay: Long,
    totalWeeks: Int
): WeekExceptions {
    if (exceptions.isEmpty()) return WeekExceptions.NONE

    // 本周周一 / 周日的 epochDay，用来把日期归到周内
    val mondayEpoch = semesterStartEpochDay + (week - 1).toLong() * 7
    fun dayOf(epochDay: Long): Int? {
        val diff = epochDay - mondayEpoch
        if (diff < 0 || diff > 6) return null
        return diff.toInt() + 1
    }
    // 周数越界时不做例外处理（与课程按 mask 铺开的判断保持一致）
    if (week !in 1..totalWeeks) return WeekExceptions.NONE

    val cancelledSlots = HashSet<Long>()
    val cancelledCourses = HashSet<Long>()
    val cancelledDays = HashSet<Int>()
    val added = HashMap<Int, MutableList<WeekExceptions.AddedBlock>>()

    fun key(day: Int, slotId: Long): Long = day.toLong() * 1_000_000L + slotId

    for (ex in exceptions) {
        when (ex.kind) {
            DayException.KIND_CANCEL_DAY -> {
                dayOf(ex.dateEpochDay)?.let { cancelledDays += it }
            }

            DayException.KIND_CANCEL_COURSE -> {
                val d = dayOf(ex.dateEpochDay) ?: continue
                // 有 courseTimeId 就只停这一段；没有才停整门课。
                // 两者 id 会撞号（两张表各自自增），必须分开存，不能塞进同一个 Set。
                if (ex.courseTimeId != null) cancelledSlots += key(d, ex.courseTimeId)
                else ex.courseId?.let { cancelledCourses += key(d, it) }
            }

            DayException.KIND_MOVE -> {
                // 原日：停掉被调走的那一段
                dayOf(ex.dateEpochDay)?.let { d ->
                    if (ex.courseTimeId != null) cancelledSlots += key(d, ex.courseTimeId)
                    else ex.courseId?.let { cancelledCourses += key(d, it) }
                }
                // 目标日：补画
                collectAdded(ex, courses, ::dayOf, added)
            }

            DayException.KIND_ADD -> collectAdded(ex, courses, ::dayOf, added)
        }
    }
    return WeekExceptions(cancelledSlots, cancelledCourses, cancelledDays, added)
}

/** 把一条「补入 / 调入」折成要画的块，塞进 added[day]。 */
private fun collectAdded(
    ex: DayException,
    courses: List<CourseWithSlots>,
    dayOf: (Long) -> Int?,
    out: MutableMap<Int, MutableList<WeekExceptions.AddedBlock>>
) {
    val targetDay = ex.targetEpochDay?.let(dayOf) ?: return
    val owner = courses.firstOrNull { it.course.id == ex.courseId } ?: return
    val origin = owner.slots.firstOrNull { it.id == ex.courseTimeId }
    val startSec = ex.targetStartSection ?: origin?.startSection ?: return
    val endSec = ex.targetEndSection ?: origin?.endSection ?: startSec
    out.getOrPut(targetDay) { ArrayList() } += WeekExceptions.AddedBlock(
        courseId = owner.course.id,
        name = owner.course.name,
        room = origin?.roomOverride ?: owner.course.room,
        teacher = origin?.teacherOverride ?: owner.course.teacher,
        start = startSec,
        end = endSec,
        category = owner.course.category,
        colorArgb = owner.course.colorArgb
    )
}

/**
 * 一次算出整周要画的块。
 *
 * 两件事：
 *  1. 同一门课、同一间教室、节次相邻的 slot 合并成一块连堂课；
 *  2. 合并后的块要把「同一格但别的周次」的 slot 也带上 —— 否则在第 7 周拖一下，
 *     1-6 周和 7-16 周会被拖成两个位置。
 */
fun buildWeekBlocks(
    courses: List<CourseWithSlots>,
    week: Int,
    exceptions: WeekExceptions = WeekExceptions.NONE
): WeekBlocks {
    val current = HashMap<Int, MutableList<Block>>(8)
    val other = HashMap<Int, MutableList<Block>>(8)

    for (c in courses) {
        for (s in c.slots) {
            val day = s.dayOfWeek
            if (day !in 1..7) continue
            // 例外日：整天停 / 停这一段 / 被调走的原位置，都不画。
            // 之前周视图完全没接例外，导致「调课在今天页生效、在周视图看不见」。
            if (day in exceptions.cancelledDays) continue
            if (exceptions.cancelledCourseKeys.contains(day.toLong() * 1_000_000L + c.course.id)) continue
            if (exceptions.cancelledSlotKeys.contains(day.toLong() * 1_000_000L + s.id)) continue
            val block = Block(
                courseId = c.course.id,
                slotIds = listOf(s.id),
                name = c.course.name,
                room = s.roomOverride ?: c.course.room,
                teacher = s.teacherOverride ?: c.course.teacher,
                start = s.startSection,
                end = s.endSection,
                category = c.course.category,
                colorArgb = c.course.colorArgb,
                mask = s.mask
            )
            val bucket = if (week in s.mask) current else other
            bucket.getOrPut(day) { ArrayList() } += block
        }
    }

    // 补入 / 调入：只进 current（它属于本周的这一天），不进 other。
    // slotIds 留空 —— 它不是 DB 里的真实时段，拖动/改时间不该按 slot 回写。
    for ((day, list) in exceptions.added) {
        if (day in exceptions.cancelledDays) continue
        val bucket = current.getOrPut(day) { ArrayList() }
        list.forEach { a ->
            bucket += Block(
                courseId = a.courseId,
                slotIds = emptyList(),
                name = a.name,
                room = a.room,
                teacher = a.teacher,
                start = a.start,
                end = a.end,
                category = a.category,
                colorArgb = a.colorArgb,
                // 补入的块只在这一天出现，mask 用它所属的那一周即可
                mask = WeekMask.of(week..week)
            )
        }
    }

    fun finish(src: Map<Int, MutableList<Block>>): Map<Int, List<Block>> {
        val out = HashMap<Int, List<Block>>(8)
        for (day in 1..7) {
            // 第一遍：同一门课、同一格、同教室同老师的多段（周次不同）先并成一块。
            // 按周拆分移动之后会出现这种数据，不并就会在同一格画出两个重叠的块。
            val grouped = LinkedHashMap<String, Block>()
            for (b in src[day].orEmpty().sortedBy { it.start }) {
                val key = "${b.courseId}|${b.start}|${b.end}|${b.room}|${b.teacher}"
                val old = grouped[key]
                grouped[key] = if (old == null) b else old.copy(
                    mask = old.mask or b.mask,
                    slotIds = old.slotIds + b.slotIds
                )
            }
            // 第二遍：相邻节次并成连堂课
            val merged = ArrayList<Block>()
            for (b in grouped.values.sortedBy { it.start }) {
                val last = merged.lastOrNull()
                // 教师也参与判断：第 7 周换老师的那一段不该和上一段并成一块
                if (last != null && last.courseId == b.courseId && last.end + 1 == b.start &&
                    last.room == b.room && last.teacher == b.teacher
                ) {
                    merged[merged.lastIndex] = last.copy(
                        end = b.end,
                        mask = last.mask or b.mask,
                        slotIds = last.slotIds + b.slotIds
                    )
                } else {
                    merged += b
                }
            }
            out[day] = keepFirstNonOverlapping(merged)
        }
        return out
    }

    return WeekBlocks(finish(current), finish(other))
}

/**
 * 同格只保留先出现的一块；与已保留块重叠（节次相交且周次有交集）的直接丢弃。
 *
 * 用户要求「一个时段只能有一门课」：业务层（KexiRepository.enforceNoOverlap）
 * 已经拦住了所有写入路径，这里只是**渲染兜底** —— 旧版本遗留的脏数据
 * 或未来某个漏网路径，最多让用户少看到一门，绝不叠在一起（叠着等于看不见）。
 */
private fun keepFirstNonOverlapping(blocks: List<Block>): List<Block> {
    if (blocks.size <= 1) return blocks
    val kept = ArrayList<Block>(blocks.size)
    for (b in blocks.sortedWith(compareBy({ it.start }, { it.end }, { it.courseId }))) {
        val clash = kept.any { k ->
            k.start <= b.end && b.start <= k.end && (k.mask.bits and b.mask.bits) != 0L
        }
        if (!clash) kept += b
    }
    return kept
}

/**
 * 灰块（「别的周的课」）被点时要跳到哪一周。
 *
 * 之前灰块 `onClick = {}` —— 用户点半天没反应，还以为卡住了。
 * 规则：优先跳到「不早于当前周」的最近一周；都过去了就跳到最后一次。
 */
fun nearestWeekOf(mask: WeekMask, from: Int): Int? {
    val weeks = mask.weeks()
    if (weeks.isEmpty()) return null
    return weeks.firstOrNull { it >= from } ?: weeks.last()
}

/**
 * 空白格点击 → 第几节。
 *
 * 参考 cakeni/CourseSchedule、shiguangschedule：点空白格直接带着「星期 + 节次」开编辑面板，
 * 比让用户先点加号再手动调更快。这里把换算抽成纯函数，方便单测钉住边界。
 *
 * @param y 点击点相对格子顶部的像素
 * @return 1..sectionCount，超出上下边界时夹到首/尾节
 */
fun sectionAtY(y: Float, cellPx: Float, sectionCount: Int): Int {
    if (sectionCount <= 0) return 1
    if (cellPx <= 0f) return 1
    return ((y / cellPx).toInt() + 1).coerceIn(1, sectionCount)
}
