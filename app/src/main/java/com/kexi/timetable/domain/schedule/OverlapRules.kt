package com.kexi.timetable.domain.schedule

import com.kexi.timetable.domain.time.WeekMask

/**
 * 一个可判定重叠的时段：星期 + 节次区间 + 周次。
 *
 * 只做判定用的最小输入，不携带课程实体；调用方自行把 `CourseDraft` / `CourseSlot`
 * 映射成它，避免各处复制「同天 + 节次相交 + 周次有交集」这套条件。
 */
data class WeekSpan(
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val mask: WeekMask
)

/**
 * 时段重叠的唯一判定。
 *
 * 与 [ConflictChecker.overlaps] 等价（同天 + 节次相交 + 周次掩码有交集），
 * 供草稿校验、OCR 质量评估、落库前冲突检查共同调用。
 */
object OverlapRules {

    /** 同一天 + 节次相交 + 周次有交集。空/零周次不参与相交。 */
    fun overlaps(a: WeekSpan, b: WeekSpan): Boolean =
        a.dayOfWeek == b.dayOfWeek &&
            a.startSection <= b.endSection && b.startSection <= a.endSection &&
            (a.mask.bits and b.mask.bits) != 0L

    /**
     * 所有互相重叠的输入下标对 `(i, j)`（`i < j`）。
     *
     * 先按 `(dayOfWeek, startSection)` 稳定排序再相邻扫描：
     * 排序后 `b.startSection >= a.startSection`，相交等价于 `b.startSection <= a.endSection`，
     * 一旦超出即可跳到下一段，避免全量两两比对。
     */
    fun draftPairs(spans: List<WeekSpan>): List<Pair<Int, Int>> {
        if (spans.size < 2) return emptyList()

        val order = spans.indices.sortedWith(
            compareBy({ spans[it].dayOfWeek }, { spans[it].startSection })
        )
        val out = ArrayList<Pair<Int, Int>>()
        for (x in order.indices) {
            val a = spans[order[x]]
            for (y in x + 1 until order.size) {
                val b = spans[order[y]]
                if (b.dayOfWeek != a.dayOfWeek) break
                if (b.startSection > a.endSection) break
                if (!overlaps(a, b)) continue
                val i = order[x]
                val j = order[y]
                out += if (i < j) i to j else j to i
            }
        }
        return out
    }

    /** [draftPairs] 的数量，供质量打分这类只关心冲突对数的调用方使用。 */
    fun overlapPairCount(spans: List<WeekSpan>): Int = draftPairs(spans).size
}