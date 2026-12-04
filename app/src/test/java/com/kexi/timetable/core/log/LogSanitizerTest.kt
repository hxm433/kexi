package com.kexi.timetable.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 日志脱敏的**隐私红线**测试。
 *
 * 这组测试的定位与普通单测不同：它守的是「日志里不能出现隐私」这条硬约束。
 * 每条「不允许出现」的断言后面必须有一个具体形态，而不是笼统的「看起来没问题」。
 */
class LogSanitizerTest {

    // ── 隐私必须被洗掉 ──────────────────────────────────────────────

    @Test
    fun `邮箱被洗掉`() {
        val out = LogSanitizer.sanitize("导入失败，用户邮箱 zhang.san@qq.com")
        assertFalse("不能留邮箱: $out", out.contains("zhang.san@qq.com"))
        assertTrue(out.contains("<email>"))
    }

    @Test
    fun `手机号被洗掉`() {
        val out = LogSanitizer.sanitize("联系方式 13812345678 解析失败")
        assertFalse("不能留手机号: $out", out.contains("13812345678"))
        assertTrue(out.contains("<phone>"))
    }

    @Test
    fun `身份证号被洗掉`() {
        val out = LogSanitizer.sanitize("id=110101199001011234")
        assertFalse("不能留身份证: $out", out.contains("110101199001011234"))
        assertTrue(out.contains("<idcard>"))
    }

    @Test
    fun `IP 地址被洗掉`() {
        val out = LogSanitizer.sanitize("连接 192.168.1.10 超时")
        assertFalse("不能留 IP: $out", out.contains("192.168.1.10"))
        assertTrue(out.contains("<ip>"))
    }

    @Test
    fun `MAC 地址被洗掉`() {
        val out = LogSanitizer.sanitize("mac=AA:BB:CC:DD:EE:FF")
        assertFalse("不能留 MAC: $out", out.lowercase().contains("aa:bb:cc:dd:ee:ff"))
        assertTrue(out.contains("<mac>"))
    }

    @Test
    fun `文件路径被洗掉（含用户目录名）`() {
        val out = LogSanitizer.sanitize("读取 /storage/emulated/0/Download/我的课表.csv 失败")
        assertFalse("不能留用户文件名: $out", out.contains("我的课表.csv"))
        assertTrue(out.contains("<path>"))
    }

    @Test
    fun `URL 查询串被洗掉（可能含 token）`() {
        val out = LogSanitizer.sanitize("请求 https://x.com/api?token=secret123&uid=42 失败")
        assertFalse("不能留 token: $out", out.contains("secret123"))
        assertTrue(out.contains("<query>"))
    }

    @Test
    fun `长数字串（学号等）被洗掉`() {
        val out = LogSanitizer.sanitize("学号 20210101123 不存在")
        assertFalse("不能留学号: $out", out.contains("20210101123"))
    }

    // ── 定位问题必需的信息不能被洗 ──────────────────────────────────

    @Test
    fun `课程名与教师名保留（定位问题必需）`() {
        val out = LogSanitizer.sanitize("课程「高等数学」导入失败，教师 张三")
        assertTrue("课程名必须保留，否则无法定位是哪门课: $out", out.contains("高等数学"))
        assertTrue("教师名保留: $out", out.contains("张三"))
    }

    @Test
    fun `包名与类名保留`() {
        val out = LogSanitizer.sanitize("com.kexi.timetable.importer.OcrEngine 初始化失败")
        assertTrue("类名必须保留: $out", out.contains("com.kexi.timetable.importer.OcrEngine"))
    }

    @Test
    fun `节次与周次数字保留`() {
        val out = LogSanitizer.sanitize("第 3-4 节 第 5-16 周 冲突")
        assertTrue("节次必须保留: $out", out.contains("3-4"))
        assertTrue("周次必须保留: $out", out.contains("5-16"))
    }

    @Test
    fun `版本号保留`() {
        val out = LogSanitizer.sanitize("版本 1.23 (24) 崩溃")
        assertTrue(out.contains("1.23"))
        assertTrue(out.contains("24"))
    }

    // ── 边界 ────────────────────────────────────────────────────────

    @Test
    fun `空字符串原样返回`() {
        assertEquals("", LogSanitizer.sanitize(""))
    }

    @Test
    fun `超长文本被截断并标记原长`() {
        val long = "a".repeat(5000)
        val out = LogSanitizer.sanitize(long)
        assertTrue("应标记截断", out.contains("已截断"))
        assertTrue("应记下原长", out.contains("5000"))
        assertTrue("截断后长度应受控", out.length < 2200)
    }

    @Test
    fun `多条规则叠加时全部生效`() {
        val out = LogSanitizer.sanitize(
            "用户 a@b.com 手机 13900001111 在 /storage/emulated/0/a.txt 出错"
        )
        assertFalse(out.contains("a@b.com"))
        assertFalse(out.contains("13900001111"))
        assertFalse(out.contains("a.txt"))
    }

    @Test
    fun `异常洗成类名加脱敏消息`() {
        val e = IllegalStateException("与「高等数学」冲突，联系方式 13800000000")
        val out = LogSanitizer.sanitizeThrowable(e)
        assertTrue("应含异常类名", out.startsWith("IllegalStateException"))
        assertFalse("消息里的手机号要洗掉", out.contains("13800000000"))
        assertTrue("课程名要保留", out.contains("高等数学"))
    }

    @Test
    fun `异常无消息时不崩`() {
        val out = LogSanitizer.sanitizeThrowable(RuntimeException())
        assertTrue(out.startsWith("RuntimeException"))
        assertTrue(out.contains("无消息"))
    }

    // ── R13 加固：带分隔符 / 其他隐私形态（原来会漏）──────────────
    //
    // 这一组是实测发现的真实缺口：用户手输时几乎一定带分隔符，
    // 而原规则只认「连续 11 位数字」，导致 `138 1234 5678` 整串放过。

    @Test
    fun `带空格的手机号被洗掉`() {
        val out = LogSanitizer.sanitize("联系 138 1234 5678 谢谢")
        assertFalse("带空格也必须洗: $out", out.contains("138 1234 5678"))
        assertTrue(out.contains("<phone>"))
    }

    @Test
    fun `带横线的手机号被洗掉`() {
        val out = LogSanitizer.sanitize("tel 138-1234-5678")
        assertFalse(out.contains("138-1234-5678"))
        assertTrue(out.contains("<phone>"))
    }

    @Test
    fun `括号包裹的手机号被洗掉`() {
        val out = LogSanitizer.sanitize("(138)12345678")
        assertFalse("括号前缀不能让它逃过: $out", out.contains("138)12345678"))
        assertTrue(out.contains("<phone>"))
    }

    @Test
    fun `加八六前缀的手机号被洗掉`() {
        val out = LogSanitizer.sanitize("+86 13812345678 拨打")
        assertFalse(out.contains("13812345678"))
    }

    @Test
    fun `带空格的身份证被洗掉`() {
        val out = LogSanitizer.sanitize("身份证 110101 19900101 1234")
        assertFalse("带空格也必须洗: $out", out.contains("19900101"))
        assertTrue(out.contains("<idcard>"))
    }

    @Test
    fun `IPv6 被洗掉`() {
        val out = LogSanitizer.sanitize("addr 2001:0db8:85a3::8a2e:0370:7334 不可达")
        assertFalse("IPv6 也是地址，必须洗: $out", out.contains("2001:0db8"))
        assertTrue(out.contains("<ipv6>"))
    }

    @Test
    fun `Windows 绝对路径被洗掉`() {
        val out = LogSanitizer.sanitize("""读取 C://Users//zhang//Desktop//课表.xlsx 失败""")
        assertFalse("Windows 路径含用户名，必须洗: $out", out.contains("zhang"))
        assertTrue(out.contains("<path>"))
    }

    @Test
    fun `带分隔符的长数字串被洗掉`() {
        val out = LogSanitizer.sanitize("学号 2021-0110-123 不存在")
        assertFalse("学号带短横也要洗: $out", out.contains("2021-0110-123"))
    }

    @Test
    fun `银行卡号被洗掉`() {
        val out = LogSanitizer.sanitize("卡号 6222 0212 3456 7890")
        assertFalse(out.contains("6222 0212"))
    }

    @Test
    fun `九位十位的号码（QQ 等）被洗掉`() {
        val out = LogSanitizer.sanitize("QQ 100200300")
        assertFalse("9-10 位纯数字也是个人信息: $out", out.contains("100200300"))
    }

    // ── 加固后的反向保护：这些绝不能被误伤 ───────────────────────────

    @Test
    fun `节次与周次区间不被误伤`() {
        val out = LogSanitizer.sanitize("第 3-4 节 第 5-16 周 冲突")
        assertTrue("节次必须保留: $out", out.contains("3-4"))
        assertTrue("周次必须保留: $out", out.contains("5-16"))
    }

    @Test
    fun `时间区间不被误伤`() {
        val out = LogSanitizer.sanitize("08:00-08:45")
        assertTrue("上课时间必须保留: $out", out.contains("08:00-08:45"))
    }

    @Test
    fun `版本号与 API 级别不被误伤`() {
        val out = LogSanitizer.sanitize("版本 1.23 (24) Android 17 (API 37)")
        assertTrue(out.contains("1.23"))
        assertTrue(out.contains("API 37"))
    }

    @Test
    fun `堆上限与架构不被误伤`() {
        val out = LogSanitizer.sanitize("堆上限 192 MB，架构 x86_64, arm64-v8a")
        assertTrue("堆上限要保留: $out", out.contains("192 MB"))
        assertTrue("架构要保留: $out", out.contains("arm64-v8a"))
    }

    @Test
    fun `包名不被误伤`() {
        val out = LogSanitizer.sanitize("com.kexi.timetable.importer.OcrEngine 失败")
        assertTrue(out.contains("com.kexi.timetable.importer.OcrEngine"))
    }
}
