package com.kexi.timetable.domain

import com.kexi.timetable.domain.time.WeekMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 周次掩码：整个 App 的周次模型只有这一个 Long。
 *
 * 单双周、跳周、补周都是不同的位型，所以位运算和文本解析必须严丝合缝 ——
 * 这里把边界（第 1 周、第 63 周、空掩码、越界数字）都钉住。
 */
class WeekMaskTest {

    @Test
    fun `解析区间`() {
        assertEquals((1..16).toList(), WeekMask.parse("1-16")!!.weeks())
    }

    @Test
    fun `解析单双周`() {
        assertEquals(listOf(1, 3, 5, 7), WeekMask.parse("1-8单")!!.weeks())
        assertEquals(listOf(2, 4, 6, 8), WeekMask.parse("1-8双")!!.weeks())
    }

    @Test
    fun `解析混合写法`() {
        assertEquals(listOf(1, 3, 5, 6, 7, 8, 9), WeekMask.parse("1,3,5-9")!!.weeks())
        assertEquals(listOf(1, 3, 5), WeekMask.parse("1、3、5")!!.weeks())
        assertEquals(listOf(1, 2, 10, 11, 12), WeekMask.parse("1-2,10-12")!!.weeks())
    }

    @Test
    fun `带周字与全角逗号`() {
        assertEquals((1..8).toList(), WeekMask.parse("1-8周")!!.weeks())
        assertEquals(listOf(1, 3), WeekMask.parse("1，3")!!.weeks())
    }

    @Test
    fun `区间写反了自动纠正`() {
        assertEquals((5..9).toList(), WeekMask.parse("9-5")!!.weeks())
    }

    @Test
    fun `解析失败返回 null`() {
        assertNull(WeekMask.parse(""))
        assertNull(WeekMask.parse("   "))
        assertNull(WeekMask.parse("周"))
        assertNull(WeekMask.parse("abc"))
        assertNull(WeekMask.parse("0"))
    }

    @Test
    fun `第 1 周与第 63 周都能表示`() {
        assertTrue(1 in WeekMask.of(1))
        assertTrue(63 in WeekMask.of(63))
        // of(63) 是「第 63 周这一周」，不是「前 63 周」
        assertEquals(1, WeekMask.of(63).count())
        assertEquals(listOf(63), WeekMask.of(63).weeks())
        // 越界的周次不会写坏掩码
        assertFalse(64 in WeekMask.of(64))
        assertFalse(0 in WeekMask.of(0))
    }

    @Test
    fun `all 不会溢出到符号位`() {
        val all = WeekMask.all(63)
        assertEquals(63, all.count())
        assertEquals(63, all.weeks().last())
        assertEquals(0, WeekMask.all(0).count())
        // 传超过 63 也不会变成负数位型
        assertEquals(63, WeekMask.all(99).count())
    }

    @Test
    fun `并集 交集 差集`() {
        val a = WeekMask.of(1, 2, 3, 4)
        val b = WeekMask.of(3, 4, 5)
        assertEquals(listOf(1, 2, 3, 4, 5), (a or b).weeks())
        assertEquals(listOf(3, 4), (a and b).weeks())
        assertEquals(listOf(1, 2), (a minus b).weeks())
        assertEquals(listOf(5), (b minus a).weeks())
    }

    @Test
    fun `连续段合并与显示`() {
        assertEquals("1-3,5", WeekMask.of(1, 2, 3, 5).display())
        assertEquals("7", WeekMask.of(7).display())
        assertEquals("", WeekMask.NONE.display())
        assertEquals(listOf(1..3, 5..5), WeekMask.of(1, 2, 3, 5).ranges())
    }

    @Test
    fun `显示能反解回原掩码`() {
        val m = WeekMask.of(1, 2, 3, 7, 8, 15)
        assertEquals(m, WeekMask.parse(m.display()))
    }

    @Test
    fun `空掩码不含任何周`() {
        assertTrue(WeekMask.NONE.isEmpty())
        assertEquals(0, WeekMask.NONE.count())
        assertTrue(WeekMask.NONE.weeks().isEmpty())
    }

    // ---------------- 超界区间的迭代裁剪（本轮修复） ----------------

    /**
     * 超大区间必须**很快**返回，且结果与「只取 1..63」一致。
     *
     * 原实现把用户输入当循环上界：`for (w in 1..999999999)` 空转（实测 10 亿次约 250ms），
     * 一百个这样的段能让导入卡 25 秒。裁剪后应瞬时返回。
     */
    @Test
    fun `超大区间被裁剪 结果与只算有效周次一致`() {
        // 先量一次「小输入」的基准耗时，再量超大区间 —— 用**比值**而不是绝对毫秒。
        //
        // 曾用 `cost < 100` 做断言，实测未修复版 10 亿次空循环只需 82ms（JIT 把
        // 循环体优化成极少指令），断言照样通过 —— 假阴性。比值才对得上「是否真的在裁剪」。
        WeekMask.parse("1-63")                                   // 预热 JIT
        val baseStart = System.nanoTime()
        repeat(20) { WeekMask.parse("1-63") }
        val base = (System.nanoTime() - baseStart) / 20.0        // 单次基准（纳秒）

        val t0 = System.nanoTime()
        val m = WeekMask.parse("1-999999999")!!
        val big = (System.nanoTime() - t0).toDouble()

        assertEquals("1-999999999 应等价于第 1..63 周", WeekMask.all(63), m)
        assertTrue(
            "超大区间耗时 ${big.toLong() / 1000}us，是正常解析（${base.toLong()}ns）的 " +
                "${"%.0f".format(big / base)} 倍 —— 超过 200 倍说明区间的上界仍被当作循环次数",
            big < base * 200
        )
    }

    @Test
    fun `完全超界的区间返回 null`() {
        // 100-200 没有任何合法周次 → acc 仍为 0 → parse 返回 null
        assertNull(WeekMask.parse("100-200"))
        assertNull(WeekMask.parse("70"))
        assertNull(WeekMask.parse("0"))
    }

    @Test
    fun `跨界区间只保留有效部分`() {
        // 60-80 → 只保留 60..63
        assertEquals(WeekMask.of(60, 61, 62, 63), WeekMask.parse("60-80"))
        // 0-3 → 只保留 1..3
        assertEquals(WeekMask.of(1, 2, 3), WeekMask.parse("0-3"))
    }

    @Test
    fun `of 区间同样被裁剪`() {
        assertEquals(WeekMask.all(63), WeekMask.of(1..999999))
        assertEquals(WeekMask.of(61, 62, 63), WeekMask.of(61..1000))
        assertEquals("完全越界的区间应为空掩码", WeekMask.NONE, WeekMask.of(100..200))
        assertEquals("反向越界区间应为空掩码", WeekMask.NONE, WeekMask.of(-50..0))
    }

}
