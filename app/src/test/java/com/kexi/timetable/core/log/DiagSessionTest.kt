package com.kexi.timetable.core.log

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 跨进程保留（会话快照）与记录档位。
 *
 * ## 守的是什么
 *
 * 1. **跨进程不丢事件链** —— 用户遇到问题后锁屏/切走，几小时后回来导出，
 *    前一段事件必须还在。实现方式是切后台写一份快照、启动时解析回来。
 * 2. **快照解析绝不致命** —— 快照文件损坏只应导致「少几条事件」，
 *    绝不能让应用启动报错。这是「诊断工具不能制造故障」的具体落地。
 * 3. **档位真的改变行为** —— 精简档不记 INFO，容量也要跟着变。
 */
class DiagSessionTest {

    @Before
    fun setUp() {
        DiagLog.clear()
        DiagLog.clearCrashFlag()
        DiagLog.setVerbosity(DiagLog.Verbosity.STANDARD)
    }

    @After
    fun tearDown() {
        DiagLog.clear()
        DiagLog.clearCrashFlag()
        DiagLog.setVerbosity(DiagLog.Verbosity.STANDARD)
    }

    // ── 编解码往返 ──────────────────────────────────────────────────

    @Test
    fun `编码再解析后内容一致`() {
        val entries = listOf(
            DiagLog.Entry(1000L, DiagLog.Level.INFO, "T1", "消息一"),
            DiagLog.Entry(2000L, DiagLog.Level.ERROR, "T2", "消息二", "细节"),
        )
        val text = DiagSessionCodec.encode(entries)
        val back = DiagSessionCodec.parse(text)
        assertEquals(2, back.size)
        assertEquals(1000L, back[0].at)
        assertEquals(DiagLog.Level.INFO, back[0].level)
        assertEquals("消息一", back[0].message)
        assertEquals("细节", back[1].detail)
    }

    @Test
    fun `空列表编码后解析为空`() {
        assertEquals(0, DiagSessionCodec.parse(DiagSessionCodec.encode(emptyList())).size)
    }

    @Test
    fun `消息里的制表符不会破坏格式`() {
        val entries = listOf(
            DiagLog.Entry(1L, DiagLog.Level.INFO, "T", "含\t制表符\t的消息")
        )
        val back = DiagSessionCodec.parse(DiagSessionCodec.encode(entries))
        assertEquals("制表符应被替换成空格，行不能被拆坏", 1, back.size)
        assertFalse("解析回来的消息不能含 TAB", back[0].message.contains('\t'))
    }

    @Test
    fun `消息里的换行不会破坏格式`() {
        val entries = listOf(
            DiagLog.Entry(1L, DiagLog.Level.INFO, "T", "第一行\n第二行")
        )
        val back = DiagSessionCodec.parse(DiagSessionCodec.encode(entries))
        assertEquals("换行必须压平，否则一条事件会被拆成两行", 1, back.size)
    }

    // ── 损坏输入必须安全 ────────────────────────────────────────────

    @Test
    fun `空文本解析为空列表`() {
        assertEquals(0, DiagSessionCodec.parse("").size)
    }

    /**
     * 头部校验必须是**真的在起作用**，不能靠「后面的行恰好不合法」蒙过。
     *
     * 这条用「格式完全正确的行，但缺头部」来测：若去掉头部校验，
     * 这些行会被当成有效事件解析出来 —— 而它们来自别的文件（比如用户的备份），
     * 混进诊断日志就是脏数据。
     */
    @Test
    fun `缺头部时即使行格式完整也拒绝解析`() {
        val text = "1700000000000\tINFO\tT\t看起来合法的事件\n"
        assertEquals("没有头部标识的文本一律不认", 0, DiagSessionCodec.parse(text).size)
    }

    @Test
    fun `头部版本不对也拒绝解析`() {
        val text = "#KEXI-DIAG-SESSION v0\n1700000000000\tINFO\tT\tmsg\n"
        assertEquals(0, DiagSessionCodec.parse(text).size)
    }

    @Test
    fun `单行损坏只丢那一行`() {
        val good = DiagSessionCodec.encode(
            listOf(
                DiagLog.Entry(1L, DiagLog.Level.INFO, "A", "好的"),
                DiagLog.Entry(2L, DiagLog.Level.INFO, "B", "也好"),
            )
        )
        val broken = good.replaceFirst("好的", "好的").let {
            // 在中间插一行垃圾
            val lines = it.lines().toMutableList()
            lines.add(2, "这不是合法行")
            lines.joinToString("\n")
        }
        val back = DiagSessionCodec.parse(broken)
        assertEquals("合法行应全部保住", 2, back.size)
    }

    @Test
    fun `时间戳非法时丢该行`() {
        val text = "#KEXI-DIAG-SESSION v1\nnotANumber\tINFO\tT\tmsg\n"
        assertEquals(0, DiagSessionCodec.parse(text).size)
    }

    @Test
    fun `级别非法时丢该行`() {
        val text = "#KEXI-DIAG-SESSION v1\n1\tNOT_A_LEVEL\tT\tmsg\n"
        assertEquals(0, DiagSessionCodec.parse(text).size)
    }

    @Test
    fun `字段不足时丢该行`() {
        val text = "#KEXI-DIAG-SESSION v1\n1\tINFO\tT\n"
        assertEquals(0, DiagSessionCodec.parse(text).size)
    }

    // ── 恢复到缓冲 ──────────────────────────────────────────────────

    @Test
    fun `恢复后事件可被读到`() {
        val entries = listOf(
            DiagLog.Entry(1L, DiagLog.Level.WARN, "Old", "上一个进程的事件")
        )
        val n = DiagLog.restoreSession(entries)
        assertEquals(1, n)
        assertEquals("上一个进程的事件", DiagLog.snapshot().single().message)
    }

    /**
     * 关键约束：本次进程已经记过事件时，**不能**再用快照覆盖。
     * 否则「切后台 → 回前台」会把同一批事件叠一遍，导出时出现重复。
     */
    @Test
    fun `本次进程已有事件时不覆盖`() {
        DiagLog.info("New", "本进程的事件")
        val n = DiagLog.restoreSession(
            listOf(DiagLog.Entry(1L, DiagLog.Level.WARN, "Old", "旧事件"))
        )
        assertEquals("不应恢复", 0, n)
        assertEquals(1, DiagLog.snapshot().size)
        assertEquals("本进程的事件", DiagLog.snapshot().single().message)
    }

    @Test
    fun `恢复时超出容量的只留最新`() {
        DiagLog.setVerbosity(DiagLog.Verbosity.COMPACT)   // 容量 100
        val many = (1..200).map {
            DiagLog.Entry(it.toLong(), DiagLog.Level.ERROR, "T", "第 $it 条")
        }
        DiagLog.restoreSession(many)
        val snap = DiagLog.snapshot()
        assertEquals(100, snap.size)
        assertEquals("应保留最新的", "第 200 条", snap.last().message)
    }

    // ── 档位 ────────────────────────────────────────────────────────

    @Test
    fun `精简档不记 INFO 但记 WARN 以上`() {
        DiagLog.setVerbosity(DiagLog.Verbosity.COMPACT)
        DiagLog.info("T", "普通节点")
        DiagLog.warn("T", "警告")
        DiagLog.error("T", "错误")
        val msgs = DiagLog.snapshot().map { it.message }
        assertFalse("精简档不该记 INFO: $msgs", msgs.contains("普通节点"))
        assertTrue("WARN 必须记", msgs.contains("警告"))
        assertTrue("ERROR 必须记", msgs.contains("错误"))
    }

    @Test
    fun `标准档记录 INFO`() {
        DiagLog.setVerbosity(DiagLog.Verbosity.STANDARD)
        DiagLog.info("T", "普通节点")
        assertEquals(1, DiagLog.snapshot().size)
    }

    @Test
    fun `档位容量按下标映射`() {
        assertEquals(DiagLog.Verbosity.COMPACT, DiagLog.Verbosity.of(0))
        assertEquals(DiagLog.Verbosity.STANDARD, DiagLog.Verbosity.of(1))
        assertEquals(DiagLog.Verbosity.VERBOSE, DiagLog.Verbosity.of(2))
    }

    @Test
    fun `非法下标回落到标准档`() {
        assertEquals(DiagLog.Verbosity.STANDARD, DiagLog.Verbosity.of(-1))
        assertEquals(DiagLog.Verbosity.STANDARD, DiagLog.Verbosity.of(99))
    }

    @Test
    fun `缩容时保留最新的事件`() {
        DiagLog.setVerbosity(DiagLog.Verbosity.STANDARD)   // 300
        repeat(250) { DiagLog.error("T", "第 $it 条") }
        assertEquals(250, DiagLog.snapshot().size)

        DiagLog.setVerbosity(DiagLog.Verbosity.COMPACT)    // 100
        val snap = DiagLog.snapshot()
        assertEquals(100, snap.size)
        assertEquals("应留下最新的", "第 249 条", snap.last().message)
        assertFalse("最旧的应被丢弃", snap.any { it.message == "第 0 条" })
    }

    @Test
    fun `扩容不丢事件`() {
        DiagLog.setVerbosity(DiagLog.Verbosity.COMPACT)
        repeat(50) { DiagLog.error("T", "第 $it 条") }
        DiagLog.setVerbosity(DiagLog.Verbosity.VERBOSE)
        assertEquals(50, DiagLog.snapshot().size)
    }

    // ── verbose：只在「详细」档记录 ──────────────────────────────────

    /**
     * 页面切换、周次切换这类高频节点只在详细档记。
     *
     * 原因：标准档 300 条缓冲若被导航事件占满，真正要看的错误会被挤掉 ——
     * 那比「记录不全面」更糟，因为它会让日志看起来「有内容但没用」。
     */
    @Test
    fun `标准档不记 verbose 事件`() {
        DiagLog.setVerbosity(DiagLog.Verbosity.STANDARD)
        DiagLog.verbose("T", "切换页面 0 → 1")
        assertEquals("标准档不该记导航事件", 0, DiagLog.snapshot().size)
    }

    @Test
    fun `精简档也不记 verbose`() {
        DiagLog.setVerbosity(DiagLog.Verbosity.COMPACT)
        DiagLog.verbose("T", "切换页面 0 → 1")
        assertEquals(0, DiagLog.snapshot().size)
    }

    @Test
    fun `详细档记 verbose`() {
        DiagLog.setVerbosity(DiagLog.Verbosity.VERBOSE)
        DiagLog.verbose("T", "切换页面 0 → 1")
        assertEquals(1, DiagLog.snapshot().size)
        assertEquals("切换页面 0 → 1", DiagLog.snapshot().single().message)
    }

    /** 详细档下 error 仍然照记，不受 verbose 开关影响。 */
    @Test
    fun `详细档下错误照常记录`() {
        DiagLog.setVerbosity(DiagLog.Verbosity.VERBOSE)
        DiagLog.error("T", "出错")
        DiagLog.verbose("T", "导航")
        assertEquals(2, DiagLog.snapshot().size)
    }
}
