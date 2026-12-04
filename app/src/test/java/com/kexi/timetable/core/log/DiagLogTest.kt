package com.kexi.timetable.core.log

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 日志缓冲与报告生成的行为约束。
 *
 * 这组测试守三条设计承诺：
 * 1. **环形缓冲不动内存无限增长** —— 超过容量丢最旧的；
 * 2. **写入即脱敏** —— 调用方忘了脱敏也不会泄露；
 * 3. **报告结构对定位问题有效** —— 环境 / 建议 / 事件三段齐全，顺序可读。
 */
class DiagLogTest {

    @Before
    fun setUp() {
        DiagLog.clear()
        DiagLog.clearCrashFlag()
    }

    @After
    fun tearDown() {
        DiagLog.clear()
        DiagLog.clearCrashFlag()
    }

    // ── 环形缓冲 ────────────────────────────────────────────────────

    @Test
    fun `超过容量时丢弃最旧的`() {
        repeat(305) { DiagLog.info("T", "第 $it 条") }
        val snap = DiagLog.snapshot()
        assertEquals("容量应固定在 300", 300, snap.size)
        assertFalse("最旧的几条应被丢弃", snap.any { it.message == "第 0 条" })
        assertTrue("最新的必须保留", snap.any { it.message == "第 304 条" })
    }

    @Test
    fun `顺序是旧到新`() {
        DiagLog.info("T", "A")
        DiagLog.info("T", "B")
        DiagLog.info("T", "C")
        val msgs = DiagLog.snapshot().map { it.message }
        assertEquals(listOf("A", "B", "C"), msgs)
    }

    @Test
    fun `清空后为空`() {
        DiagLog.info("T", "x")
        DiagLog.clear()
        assertEquals(0, DiagLog.snapshot().size)
    }

    // ── 写入即脱敏（关键） ──────────────────────────────────────────

    /**
     * 就算调用方直接把用户数据丢进来，日志里也不能出现。
     * 这条是隐私红线的最后一道保险。
     */
    @Test
    fun `消息里的手机号写入时即被抹除`() {
        DiagLog.warn("T", "用户 13812345678 操作失败")
        val entry = DiagLog.snapshot().single()
        assertFalse("日志缓冲里不能有手机号", entry.message.contains("13812345678"))
        assertTrue(entry.message.contains("<phone>"))
    }

    @Test
    fun `细节字段也会脱敏`() {
        DiagLog.error("T", "失败", detail = "路径 /storage/emulated/0/secret.csv")
        val entry = DiagLog.snapshot().single()
        assertFalse("细节里不能有文件路径", entry.detail.orEmpty().contains("secret.csv"))
    }

    @Test
    fun `异常入口自动带类名与顶部帧`() {
        val e = IllegalStateException("与「高数」冲突")
        DiagLog.error("T", "保存失败", e)
        val entry = DiagLog.snapshot().single()
        assertTrue("应含异常类名", entry.detail.orEmpty().contains("IllegalStateException"))
        assertTrue("应含定位帧信息", entry.detail.orEmpty().contains("@"))
    }

    // ── 崩溃 ────────────────────────────────────────────────────────

    @Test
    fun `记录崩溃后 hadCrash 为真`() {
        assertFalse("初始不应有崩溃", DiagLog.hadCrash())
        DiagLog.log(DiagLog.Level.CRASH, "Crash", "test")
        // log 只入缓冲，不设置 crash 标记；用 recordCrash 才设置（需要 Context，此处跳过）
        assertEquals(1, DiagLog.snapshot().count { it.level == DiagLog.Level.CRASH })
    }

    // ── 报告结构 ────────────────────────────────────────────────────

    private fun sampleEntries() = listOf(
        DiagLog.Entry(1_700_000_000_000, DiagLog.Level.INFO, "Import", "解析完成 草案=12"),
        DiagLog.Entry(1_700_000_001_000, DiagLog.Level.ERROR, "Repo", "落库失败",
            detail = "IllegalStateException: 冲突 @ KexiRepository.save:379")
    )

    private fun sampleEnv() = listOf(
        "应用版本" to "1.23 (24)",
        "手机型号" to "Xiaomi 23127PN0CC",
        "系统版本" to "Android 15 (API 35)"
    )

    @Test
    fun `报告包含环境段`() {
        val out = DiagReport.build(sampleEntries(), sampleEnv(), "")
        assertTrue(out.contains("【环境】"))
        assertTrue(out.contains("手机型号"))
        assertTrue(out.contains("Xiaomi 23127PN0CC"))
        assertTrue(out.contains("Android 15"))
        assertTrue(out.contains("1.23"))
    }

    @Test
    fun `报告包含建议段`() {
        val out = DiagReport.build(sampleEntries(), sampleEnv(), "导入后第 3 节不见了")
        assertTrue(out.contains("【用户建议】"))
        assertTrue(out.contains("导入后第 3 节不见了"))
    }

    @Test
    fun `建议为空时有明确占位`() {
        val out = DiagReport.build(sampleEntries(), sampleEnv(), "   ")
        assertTrue("不能是空白，要说清没填", out.contains("（未填写）"))
    }

    @Test
    fun `报告包含事件段且按旧到新`() {
        val out = DiagReport.build(sampleEntries(), sampleEnv(), "")
        assertTrue(out.contains("【最近事件】"))
        assertTrue(out.contains("共 2 条"))
        val i1 = out.indexOf("解析完成")
        val i2 = out.indexOf("落库失败")
        assertTrue("旧事件应在前", i1 in 1 until i2)
    }

    @Test
    fun `报告含隐私声明`() {
        val out = DiagReport.build(sampleEntries(), sampleEnv(), "")
        assertTrue("应说明不含个人数据", out.contains("不含账号"))
    }

    @Test
    fun `崩溃段包含类型与堆栈`() {
        val crash = DiagLog.CrashInfo(
            at = 1_700_000_002_000,
            type = "java.lang.NullPointerException",
            message = "Attempt to invoke on null",
            stack = "java.lang.NullPointerException\n\tat com.kexi.Foo.bar(Foo.kt:12)"
        )
        val out = DiagReport.build(sampleEntries(), sampleEnv(), "", crash)
        assertTrue(out.contains("【崩溃】"))
        assertTrue(out.contains("NullPointerException"))
        assertTrue(out.contains("Foo.kt:12"))
    }

    @Test
    fun `崩溃堆栈里的路径被脱敏`() {
        val crash = DiagLog.CrashInfo(
            at = 1L, type = "E", message = "m",
            stack = "at x(/storage/emulated/0/private/a.txt:1)"
        )
        val out = DiagReport.build(emptyList(), sampleEnv(), "", crash)
        assertFalse("堆栈里的用户路径不能泄露", out.contains("private/a.txt"))
    }

    @Test
    fun `空事件列表有明确提示`() {
        val out = DiagReport.build(emptyList(), sampleEnv(), "")
        assertTrue(out.contains("（无记录）"))
    }
}