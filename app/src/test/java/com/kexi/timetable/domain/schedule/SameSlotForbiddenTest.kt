package com.kexi.timetable.domain.schedule

import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.time.WeekMask
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「同一时间段不能出现两节课」的判定口径。
 *
 * 用户要求：**绝对不可以**，一个格子里不能左一节课右一节课。
 *
 * 判定必须同时满足三条才算冲突 —— 少任何一条都会误杀合法场景：
 *
 * | 条件 | 为什么不能省 |
 * |---|---|
 * | 同一天 | 周一第 1 节与周二第 1 节显然不冲突 |
 * | 节次区间相交 | 第 1 节与第 2 节不冲突（相邻但不重叠） |
 * | **周次有交集** | 单周课与双周课在同一格是完全合法的排法 |
 *
 * 第三条最容易被漏掉。如果只看「天 + 节次」，那些「单周上 A 课、双周上 B 课」的
 * 正常课表会被判成冲突，用户根本无法保存。
 *
 * 这些测试锁的是 `ConflictChecker.overlaps` 的语义。仓库层的 [KexiRepository.enforceNoOverlap]
 * 直接复用它，所以这里测对了，强制禁止的口径就对了。
 */
class SameSlotForbiddenTest {

    private fun slot(
        day: Int, start: Int, end: Int, weeks: String = "1-16"
    ): CourseSlot = CourseSlot(
        id = 0, courseId = 0, dayOfWeek = day,
        startSection = start, endSection = end,
        mask = WeekMask.parse(weeks) ?: error("周次解析失败: $weeks")
    )

    @Test
    fun `同天同节次同周次 必须判为冲突`() {
        assertTrue(
            "同一格放两节课，就是用户明确禁止的情况",
            ConflictChecker.overlaps(slot(1, 1, 2), slot(1, 1, 2))
        )
    }

    @Test
    fun `同天部分重叠 判为冲突`() {
        // 1-2 节与 2-3 节在第 2 节上重叠
        assertTrue(ConflictChecker.overlaps(slot(1, 1, 2), slot(1, 2, 3)))
    }

    /** 一格被完全包住也是冲突。 */
    @Test
    fun `一个完全包含另一个 判为冲突`() {
        assertTrue(ConflictChecker.overlaps(slot(1, 1, 4), slot(1, 2, 3)))
        assertTrue("反向也应成立", ConflictChecker.overlaps(slot(1, 2, 3), slot(1, 1, 4)))
    }

    /** 相邻不算重叠：第 1-2 节与第 3-4 节是两次课，常见排法。 */
    @Test
    fun `相邻但不重叠 不算冲突`() {
        assertFalse(
            "第 1-2 节与第 3-4 节相邻不重叠，必须允许",
            ConflictChecker.overlaps(slot(1, 1, 2), slot(1, 3, 4))
        )
    }

    @Test
    fun `不同天 不算冲突`() {
        assertFalse(ConflictChecker.overlaps(slot(1, 1, 2), slot(2, 1, 2)))
    }

    /**
     * 单周课与双周课在同一格 —— 合法。
     *
     * 这是「周次有交集」这条判据的意义所在。若把它去掉，
     * 「单周高数、双周物理」这种排法就存不进去。
     */
    @Test
    fun `单周与双周同格 不算冲突`() {
        val odd = slot(1, 1, 2, "1-15单")    // 单周（1,3,5…15）
        val even = slot(1, 1, 2, "2-16双")   // 双周（2,4,6…16）
        assertFalse(
            "单周课与双周课不共享任何一周，必须允许同时占同一格",
            ConflictChecker.overlaps(odd, even)
        )
    }

    /** 周次部分重叠才冲突。 */
    @Test
    fun `周次部分重叠 判为冲突`() {
        val a = slot(1, 1, 2, "1-8")
        val b = slot(1, 1, 2, "5-16")     // 与 1-8 在 5-8 周重叠
        assertTrue(ConflictChecker.overlaps(a, b))
    }

    /** 周次完全不相交。 */
    @Test
    fun `周次完全不相交 不算冲突`() {
        assertFalse(ConflictChecker.overlaps(slot(1, 1, 2, "1-8"), slot(1, 1, 2, "9-16")))
    }

    /** 全周课与任意周次都冲突。 */
    @Test
    fun `全周课与单周课冲突`() {
        assertTrue(ConflictChecker.overlaps(slot(1, 1, 2, "1-20"), slot(1, 1, 2, "3-3")))
    }

    /**
     * 三段交叠的传递性：A 与 B 冲突、B 与 C 冲突时，A 与 C 未必冲突。
     * 这是「逐个比对」而非「按簇判断」的依据 —— 仓库护栏用的是逐对比较。
     */
    @Test
    fun `逐对比较不做传递推断`() {
        val a = slot(1, 1, 2, "1-8")
        val b = slot(1, 2, 3, "1-8")
        val c = slot(1, 3, 4, "1-8")
        assertTrue("A-B 重叠", ConflictChecker.overlaps(a, b))
        assertTrue("B-C 重叠", ConflictChecker.overlaps(b, c))
        assertFalse("A-C 不重叠（1-2 与 3-4 相邻）", ConflictChecker.overlaps(a, c))
    }
}