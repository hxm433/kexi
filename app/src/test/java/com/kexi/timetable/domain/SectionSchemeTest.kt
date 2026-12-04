package com.kexi.timetable.domain

import com.kexi.timetable.domain.model.SectionScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 节次时间的编辑规则。
 *
 * 关键原则：**时间可以任意填，顺序不设限，后续节次不被牵连**。
 * 节次的先后由节号决定（网格上的行），与钟点无关；
 * 冲突判定也只看「天 + 节次」，所以放开时间不会破坏冲突校验。
 */
class SectionSchemeTest {

    private fun scheme() = SectionScheme(
        id = 1, name = "默认", uniform = true,
        firstStartMinute = 8 * 60, sectionMinutes = 45, breakMinutes = 10, slotCount = 12
    )

    @Test
    fun `统一节次按 45+10 连排`() {
        val s = scheme().effectiveSlots()
        assertEquals(12, s.size)
        assertEquals(8 * 60, s[0].startMinute)
        assertEquals(8 * 60 + 45, s[0].endMinute)
        assertEquals(8 * 60 + 55, s[1].startMinute)   // 08:55
        assertEquals(8 * 60 + 55 + 45, s[1].endMinute)
        assertEquals(9 * 60 + 50, s[2].startMinute)   // 09:50
    }

    /**
     * 改**结束**时间 → 后面整体平移相同分钟数。
     *
     * 这条规则替代了原来「改一节只动这一节 后面保持原样」。
     * 原规则的问题：把第 1 节从 45 分钟改成 60 分钟，第 2 节仍 08:55 开始，
     * 于是第 1 节（08:00–09:00）和第 2 节（08:55–09:40）**时间重叠**，
     * 课间被吃掉，用户得逐节手工往后改。
     */
    @Test
    fun `改结束时间 后面整体顺延相同分钟数`() {
        val s = scheme().withSlotTime(1, newEnd = 9 * 60 + 45)   // 08:45 → 09:45，多了 60 分钟
        val b = s.effectiveSlots()
        assertEquals(9 * 60 + 45, b[0].endMinute)
        assertEquals("第 2 节应顺延 60 分钟", 8 * 60 + 55 + 60, b[1].startMinute)
        assertEquals("第 3 节应顺延 60 分钟", 9 * 60 + 50 + 60, b[2].startMinute)
        // 未受影响的前缀：第 1 节开始时间不变
        assertEquals(8 * 60, b[0].startMinute)
    }

    /**
     * 只改**开始**时间 → 后面不动。
     *
     * 语义是「把这节课挪个位置」，没有理由牵连全表。
     */
    @Test
    fun `只改开始时间 后面不动`() {
        val s = scheme().withSlotTime(2, newStart = 9 * 60)      // 第 2 节 08:55 → 09:00
        val b = s.effectiveSlots()
        assertEquals(9 * 60, b[1].startMinute)
        assertEquals("第 3 节不该被顺延", 9 * 60 + 50, b[2].startMinute)
        assertEquals("第 4 节不该被顺延", 10 * 60 + 45, b[3].startMinute)
    }

    /** 平移量只看结束时间差，与开始时间怎么变无关（顺序无关性）。 */
    @Test
    fun `同时改开始与结束 只按结束差顺延`() {
        // 第 2 节 08:55–09:40 → 09:10–10:30。开始 +15，结束 +50。
        val s = scheme().withSlotTime(2, newStart = 9 * 60 + 10, newEnd = 10 * 60 + 30)
        val b = s.effectiveSlots()
        assertEquals(9 * 60 + 10, b[1].startMinute)
        assertEquals(10 * 60 + 30, b[1].endMinute)
        assertEquals("顺延量应等于结束差 50 分钟", 9 * 60 + 50 + 50, b[2].startMinute)
    }

    /** 缩短时长 → 后面整体前移（负向平移）。 */
    @Test
    fun `缩短结束时间 后面整体前移`() {
        val s = scheme().withSlotTime(1, newEnd = 8 * 60 + 30)   // 45 → 30 分钟，少 15
        val b = s.effectiveSlots()
        assertEquals(8 * 60 + 30, b[0].endMinute)
        assertEquals("第 2 节应前移 15 分钟", 8 * 60 + 55 - 15, b[1].startMinute)
    }

    /** 顺延后不得越界到次日：夹到 24:00 以内。 */
    @Test
    fun `顺延不会把后面推出当天`() {
        // 把第 1 节结束推到 23:00，顺延量巨大，后面各节必然越界
        val s = scheme().withSlotTime(1, newEnd = 23 * 60)
        val b = s.effectiveSlots()
        b.forEach { sl ->
            assertTrue("节次 ${sl.idx} 的开始时间越界: ${sl.startMinute}", sl.startMinute in 0..(24 * 60 - 1))
            assertTrue("节次 ${sl.idx} 的结束时间越界: ${sl.endMinute}", sl.endMinute in 1..(24 * 60))
            assertTrue("节次 ${sl.idx} 结束必须晚于开始", sl.endMinute > sl.startMinute)
        }
    }

    @Test
    fun `改长再改回来能回到原值`() {
        val base = scheme()
        val longer = base.withSlotTime(1, newEnd = 9 * 60 + 45)
        val back = longer.withSlotTime(1, newEnd = 8 * 60 + 45)
        assertEquals(8 * 60 + 45, back.effectiveSlots()[0].endMinute)
    }

    @Test
    fun `可以改到比前一节更早`() {
        // 顺序不再受限：第 2 节可以比第 1 节还早
        val s = scheme().withSlotTime(2, newStart = 7 * 60, newEnd = 7 * 60 + 30)
        val slots = s.effectiveSlots()
        assertEquals(7 * 60, slots[1].startMinute)
        assertEquals(7 * 60 + 30, slots[1].endMinute)
        assertEquals("第 1 节不该被改动", 8 * 60, slots[0].startMinute)
    }

    @Test
    fun `分钟可以精确到任意值`() {
        val s = scheme().withSlotTime(3, newStart = 9 * 60 + 37, newEnd = 10 * 60 + 7)
        val slot = s.effectiveSlots()[2]
        assertEquals(9 * 60 + 37, slot.startMinute)
        assertEquals(10 * 60 + 7, slot.endMinute)
    }

    @Test
    fun `结束不能等于或早于开始`() {
        val s = scheme().withSlotTime(4, newStart = 9 * 60, newEnd = 9 * 60)
        val slot = s.effectiveSlots()[3]
        assertEquals(9 * 60, slot.startMinute)
        assertTrue("结束必须晚于开始", slot.endMinute > slot.startMinute)
    }

    @Test
    fun `越界的时间被夹回当天`() {
        val s = scheme().withSlotTime(5, newStart = 30 * 60, newEnd = 31 * 60)
        val slot = s.effectiveSlots()[4]
        assertTrue(slot.startMinute <= 24 * 60 - 1)
        assertTrue(slot.endMinute <= 24 * 60)
    }

    @Test
    fun `改完仍然是完整的一套节次`() {
        val s = scheme().withSlotTime(6, newStart = 9 * 60 + 3)
        assertEquals(12, s.effectiveSlots().size)
        assertEquals(12, s.slotCount)
        assertEquals(false, s.uniform)
        // 节号连续，行次不变
        assertEquals((1..12).toList(), s.effectiveSlots().map { it.idx })
    }

    // ---------------- withGroupCount 的边界（原先零覆盖） ----------------

    /**
     * 加到上限后再加，必须**原样返回同一个对象**（`===` 相同）。
     *
     * 这直接对应一个真实缺陷：调用方 `SettingsScreen` 原来是「先 withGroupCount，
     * 再无条件 setMorningCount(mCount+1)」。当 withGroupCount 因达上限而返回 this 时，
     * 设置里的分组边界被改了，而方案里的节数没变 —— 上午显示「21」却只列出 20 行，
     * 下午起点后移、晚上被吃掉。
     *
     * 用 `===` 而不是 `==`：调用方就是靠引用相等判断「有没有真的改」，
     * 若将来有人改成返回 `copy()`，`==` 仍相等而 `===` 不等 —— 必须锁住引用语义。
     */
    @Test
    fun `加到总节数上限后返回同一个对象`() {
        val base = SectionScheme(
            id = 1, name = "满", uniform = false,
            slotCount = SectionScheme.MAX_TOTAL_SECTIONS,
            slots = (1..SectionScheme.MAX_TOTAL_SECTIONS).map {
                SectionSlotLike(it, 8 * 60 + (it - 1) * 55, 8 * 60 + (it - 1) * 55 + 45)
            }
        )
        val one = base.withGroupCount(SectionScheme.MAX_TOTAL_SECTIONS, 0, 0, SectionScheme.MAX_TOTAL_SECTIONS + 1)
        assertSame("已达上限时必须是同一引用，调用方靠它判断「没改」", base, one)
    }

    @Test
    fun `加到上限之前仍会正常增加`() {
        val base = SectionScheme(
            id = 1, name = "少", uniform = false, slotCount = 4,
            slots = (1..4).map { SectionSlotLike(it, 8 * 60 + (it - 1) * 55, 8 * 60 + (it - 1) * 55 + 45) }
        )
        val more = base.withGroupCount(4, 0, 0, 5)
        assertNotSame("未达上限时必须真的新增", base, more)
        assertEquals(5, more.effectiveSlots().size)
        assertEquals(5, more.slotCount)
    }

    @Test
    fun `某组为 0 时再减返回同一个对象`() {
        val base = scheme()
        val less = base.withGroupCount(0, 0, 0, -1)
        assertSame("组内已无节次可减时必须原样返回", base, less)
    }

    @Test
    fun `增删节后节号连续且从 1 开始`() {
        val base = scheme()
        val more = base.withGroupCount(4, 4, 2, 5)
        assertEquals(more.slotCount, more.effectiveSlots().size)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13),
            more.effectiveSlots().map { it.idx })
    }

    /** 测试内用的轻量构造：避免与 SectionSlot 的 kind 默认值纠缠。 */
    private fun SectionSlotLike(idx: Int, start: Int, end: Int) =
        com.kexi.timetable.domain.model.SectionSlot(idx, start, end)

}
