package com.kexi.timetable.importer

import com.kexi.timetable.domain.time.WeekMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 周次表达式。
 *
 * 这一层被所有通道共用，错一次全部通道一起错 —— 最该先钉死的部分。
 */
class WeekExpressionTest {

    @Test
    fun `连续区间`() {
        assertEquals((1..16).toList(), parseWeeks("1-16"))
        assertEquals((1..16).toList(), parseWeeks("1~16"))
        assertEquals((1..16).toList(), parseWeeks("第1-16周"))
        assertEquals((1..16).toList(), parseWeeks("1-16周"))
    }

    @Test
    fun `单双周`() {
        assertEquals(listOf(1, 3, 5, 7, 9, 11, 13, 15), parseWeeks("1-16单", 25))
        assertEquals(listOf(2, 4, 6, 8, 10, 12, 14, 16), parseWeeks("1-16双", 25))
        assertEquals(listOf(1, 3, 5), parseWeeks("1-6单", 25))
        assertEquals(listOf(2, 4, 6), parseWeeks("1-6（双）", 25))
    }

    @Test
    fun `枚举与混合`() {
        assertEquals(listOf(1, 3, 5), parseWeeks("1,3,5"))
        assertEquals(listOf(1, 3, 5), parseWeeks("1、3、5"))
        assertEquals(listOf(1, 2, 3, 8, 9, 10), parseWeeks("1-3,8-10"))
    }

    @Test
    fun `全周`() {
        assertEquals((1..20).toList(), parseWeeks("全周", 20))
    }

    @Test
    fun `超出学期总周数会被裁掉`() {
        assertEquals((1..20).toList(), parseWeeks("1-30", 20))
    }

    /**
     * 超大区间必须**既不 OOM 也不长时间卡住**。
     *
     * 原实现 `for (w in a..b) out += w` 把用户输入当循环上界，而 `out` 是
     * `LinkedHashSet<Integer>` —— 表格里填「1-999999999」会尝试装箱存 10 亿个 Integer，
     * 实测在 512MB 堆下直接 OutOfMemoryError，导入崩溃。
     * 这种输入完全来自外部文件，用户自己不会手打，但一个畸形表格就能触发。
     */
    @Test
    fun `超大区间不会 OOM 且结果正确`() {
        val r = parseWeeks("1-999999999", 20)
        assertEquals("超大区间应裁成 1..20", (1..20).toList(), r)
    }

    @Test
    fun `负号起始值被安全拒绝`() {
        // 注意：负号本身也是分隔符，`-999999999-999999999` 会被 split 成 3 段，
        // 段数不为 2 → 走单值分支 → toIntOrNull 失败 → 返回 null。
        // 这是「安全拒绝」而非「裁剪」，两者都可以接受，但不能误以为被裁成了 1..20。
        assertNull("负号输入应被拒绝而不是静默裁剪", parseWeeks("-999999999-999999999", 20))
    }

    @Test
    fun `totalWeeks 为 0 时超大区间返回 null`() {
        assertNull("没有任何合法周次", parseWeeks("1-999999999", 0))
    }

    @Test
    fun `无法解析返回 null`() {
        assertNull(parseWeeks("随便"))
        assertNull(parseWeeks(""))
        assertNull(parseWeeks("abc"))
    }

    @Test
    fun `星期词表`() {
        assertEquals(1, dayIndexOf("周一"))
        assertEquals(1, dayIndexOf("星期一"))
        assertEquals(1, dayIndexOf("礼拜一"))
        assertEquals(7, dayIndexOf("周日"))
        assertEquals(7, dayIndexOf("星期天"))
        assertEquals(3, dayIndexOf("周三"))
        assertEquals(3, dayIndexOf("3"))
        assertNull(dayIndexOf("周八"))
    }

    @Test
    fun `周次显示能压回区间`() {
        val mask = WeekMask.of(1, 2, 3, 4)
        assertEquals("1-4", mask.display())
        assertTrue(mask.count() == 4)
    }
}
