package com.kexi.timetable.domain

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.model.SectionSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「上午 / 下午 / 晚上各自起排」与「顺延不跨段」。
 *
 * ## 修的是什么
 *
 * 旧默认是 `uniform = true` 从 08:00 一路连排：
 * 第 4 节 10:45–11:30，第 5 节 **11:40** 开始 —— 下午第一节课落在中午，
 * 与真实作息完全不符（用户截图里 5/6/7/8 节是 11:40、12:35、13:30、14:25）。
 *
 * 现在每组从自己的固定起点开始（8:00 / 14:00 / 19:00），组间天然空出午休。
 */
class GroupedSchemeTest {

    @Test
    fun `默认按 8 点 14 点 19 点三段起排`() {
        val s = SectionScheme.grouped(4, 4, 4)
        val secs = s.effectiveSlots()

        assertEquals("12 节课", 12, secs.size)
        assertEquals("上午第一节 08:00", 8 * 60, secs[0].startMinute)
        assertEquals("上午最后一节 10:45", 10 * 60 + 45, secs[3].startMinute)

        // 下午第一节必须从 14:00 开始，而不是紧接着上午的 11:40
        assertEquals("下午第一节 14:00", 14 * 60, secs[4].startMinute)
        assertEquals("下午最后一节 16:45", 16 * 60 + 45, secs[7].startMinute)

        // 晚上第一节从 19:00 开始
        assertEquals("晚上第一节 19:00", 19 * 60, secs[8].startMinute)
    }

    @Test
    fun `组间不留出午休就不是分开排`() {
        val s = SectionScheme.grouped(4, 4, 4)
        val secs = s.effectiveSlots()
        val morningEnd = secs[3].endMinute      // 11:30
        val afternoonStart = secs[4].startMinute // 14:00
        assertTrue(
            "上午结束到下午开始之间必须留出午休（当前只差 ${afternoonStart - morningEnd} 分钟）",
            afternoonStart - morningEnd >= 60
        )
    }

    @Test
    fun `节号连续且不含午休`() {
        val s = SectionScheme.grouped(4, 4, 4)
        val secs = s.effectiveSlots()
        assertEquals("编号应为 1..12", (1..12).toList(), secs.map { it.idx })
        assertEquals("默认方案不该塞 BREAK", 0, secs.count { it.kind == SectionSlot.KIND_BREAK })
    }

    @Test
    fun `各组节数按参数分配`() {
        val s = SectionScheme.grouped(morningCount = 3, afternoonCount = 5, eveningCount = 2)
        val secs = s.effectiveSlots()
        assertEquals("总节数 3+5+2", 10, secs.size)
        assertEquals("下午第一节是第 4 节", 4, secs[3].idx)
        assertEquals("下午从 14:00 起", 14 * 60, secs[3].startMinute)
        assertEquals("晚上第一节是第 9 节", 9, secs[8].idx)
        assertEquals("晚上从 19:00 起", 19 * 60, secs[8].startMinute)
    }

    // ── 顺延不跨段 ──────────────────────────────────────────────

    /**
     * 改上午最后一节的结束时间，只影响上午，不推动下午/晚上。
     *
     * 这是用户的原话：「课程时间顺延只在各自的时间段」。
     */
    @Test
    fun `改上午末节结束时间不影响下午`() {
        val base = SectionScheme.grouped(4, 4, 4)
        val secs = base.effectiveSlots()
        val afternoonBefore = secs[4].startMinute
        val eveningBefore = secs[8].startMinute

        // 第 4 节 10:45–11:30 → 结束延后 10 分钟（11:40），groupLastIdx=4
        val after = base.withSlotTime(4, newEnd = 11 * 60 + 40, groupLastIdx = 4)
        val a = after.effectiveSlots()

        assertEquals("下午第一节不该被推动", afternoonBefore, a[4].startMinute)
        assertEquals("晚上第一节不该被推动", eveningBefore, a[8].startMinute)
        assertEquals("第 4 节本身结束时间按新值", 11 * 60 + 40, a[3].endMinute)
    }

    /** 组内顺延必须生效（否则等于没联动）。 */
    @Test
    fun `改上午中间节结束时间推动上午后续`() {
        val base = SectionScheme.grouped(4, 4, 4)
        val sec2Before = base.effectiveSlots()[1].startMinute

        // 第 1 节 08:00–08:45 → 结束延后 5 分钟
        val after = base.withSlotTime(1, newEnd = 8 * 60 + 50, groupLastIdx = 4)
        val a = after.effectiveSlots()

        assertEquals("上午第 2 节应顺延 5 分钟", sec2Before + 5, a[1].startMinute)
        assertEquals("下午不应受影响", 14 * 60, after.effectiveSlots()[4].startMinute)
    }

    /** 不传 groupLastIdx 时保持旧行为（整表平移），用于兼容既有调用。 */
    @Test
    fun `不传组边界时仍整表平移`() {
        val base = SectionScheme.grouped(4, 4, 4)
        val afternoonBefore = base.effectiveSlots()[4].startMinute
        val after = base.withSlotTime(4, newEnd = 11 * 60 + 40)
        assertNotEquals(
            "不传边界时应保持旧的整表平移行为",
            afternoonBefore,
            after.effectiveSlots()[4].startMinute
        )
    }

    // ── 起始时刻是默认值，不是硬编码 ──────────────────────────────

    /** 三段起点全部由参数决定，传入什么就用什么。 */
    @Test
    fun `三段起始时刻按参数生成`() {
        val s = SectionScheme.grouped(
            morningCount = 4, afternoonCount = 4, eveningCount = 4,
            morningStart = 8 * 60 + 20,
            afternoonStart = 13 * 60 + 30,
            eveningStart = 18 * 60 + 40
        )
        val secs = s.effectiveSlots()
        assertEquals("上午可选 08:20", 8 * 60 + 20, secs[0].startMinute)
        assertEquals("下午可选 13:30", 13 * 60 + 30, secs[4].startMinute)
        assertEquals("晚上可选 18:40", 18 * 60 + 40, secs[8].startMinute)
    }

    /** 改下午起点只平移下午，上午与晚上完全不动。 */
    @Test
    fun `改某段起点只平移该段`() {
        val base = SectionScheme.grouped(4, 4, 4)
        val morningBefore = base.effectiveSlots().take(4).map { it.startMinute }
        val eveningBefore = base.effectiveSlots().drop(8).map { it.startMinute }

        // 下午 4 节从第 5 节起；13:30 开始
        val after = base.withGroupStart(group = 1, firstIdx = 5, newStart = 13 * 60 + 30)
        val secs = after.effectiveSlots()

        assertEquals("下午第一节应为 13:30", 13 * 60 + 30, secs[4].startMinute)
        assertEquals("上午不应被改动", morningBefore, secs.take(4).map { it.startMinute })
        assertEquals("晚上不应被改动", eveningBefore, secs.drop(8).map { it.startMinute })
    }

    /** 段内相对间隔保持不变（整段搬家，而不是重排）。 */
    @Test
    fun `改起点保持段内间隔`() {
        val base = SectionScheme.grouped(4, 4, 4)
        val before = base.effectiveSlots().drop(4).take(4)
        val after = base.withGroupStart(1, 5, 13 * 60).effectiveSlots().drop(4).take(4)

        for (i in before.indices) {
            assertEquals(
                "第 ${i + 1} 节的段内相对位置不应变",
                before[i].startMinute - before[0].startMinute,
                after[i].startMinute - after[0].startMinute
            )
            assertEquals("节长不应变", before[i].endMinute - before[i].startMinute, after[i].endMinute - after[i].startMinute)
        }
    }

    /** 起点不变时是空操作（不产生无意义的重写）。 */
    @Test
    fun `起点不变时不改动`() {
        val base = SectionScheme.grouped(4, 4, 4)
        val same = base.withGroupStart(0, 1, 8 * 60)
        assertEquals(
            "起点未变时应原样返回",
            base.effectiveSlots().map { it.startMinute },
            same.effectiveSlots().map { it.startMinute }
        )
    }
}