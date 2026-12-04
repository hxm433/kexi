package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.parser.IcsParser
import com.kexi.timetable.importer.parser.TextParser
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * ICS 解析器的双实现对照（行为等价重写 · P2-c）。
 *
 * ICS 的特殊性：**它只有绝对时间**，必须靠学校的节次表把 `08:00-09:40` 反推成
 * 「第 1-2 节」，再用学期起始日把日期换算成第几周。因此这里的等价性必须
 * 在「节次表 × 学期起点 × 总周数 × 单页最大节次」这个四维参数下都比。
 */
class IcsParserEquivalenceTest {

    private val scheme = SectionScheme(
        name = "默认", uniform = true, firstStartMinute = 8 * 60,
        sectionMinutes = 45, breakMinutes = 10, slotCount = 12
    )

    private val semesterStarts = listOf(LocalDate.of(2026, 9, 7), LocalDate.of(2026, 2, 23))
    private val weekCounts = listOf(16, 20)
    private val maxSections = listOf(12, 15)

    private fun ics(vararg lines: String): String =
        (listOf("BEGIN:VCALENDAR", "VERSION:2.0") + lines.toList() + "END:VCALENDAR")
            .joinToString("\r\n")

    private fun event(
        summary: String? = "高等数学",
        dtstart: String? = "20260907T080000",
        dtend: String? = "20260907T093500",
        rrule: String? = null,
        exdate: String? = null,
        location: String = "教三201",
        description: String = "张伟·周一 1-2 节·1-16 周"
    ): String = buildString {
        appendLine("BEGIN:VEVENT")   // 故意用 \n：解析器两条都要能吃
        summary?.let { appendLine("SUMMARY:$it") }
        dtstart?.let { appendLine("DTSTART:$it") }
        dtend?.let { appendLine("DTEND:$it") }
        rrule?.let { appendLine("RRULE:$it") }
        exdate?.let { appendLine("EXDATE:$it") }
        appendLine("LOCATION:$location")
        appendLine("DESCRIPTION:$description")
        appendLine("END:VEVENT")
    }

    private fun corpus(): List<String> {
        val out = ArrayList<String>()

        // 真实样本
        for (n in Fixtures.names()) if (n.endsWith(".ics")) out += Fixtures.text(n)

        // 基础 / 无 RRULE
        out += ics(event())
        // RRULE 变体
        out += ics(event(rrule = "FREQ=WEEKLY;INTERVAL=1;COUNT=16"))
        out += ics(event(rrule = "FREQ=WEEKLY;COUNT=8"))
        out += ics(event(rrule = "FREQ=WEEKLY;INTERVAL=2;COUNT=8"))
        out += ics(event(rrule = "FREQ=WEEKLY;UNTIL=20261220T000000Z"))
        out += ics(event(rrule = "FREQ=WEEKLY;INTERVAL=3;UNTIL=20270101"))
        out += ics(event(rrule = "FREQ=WEEKLY"))
        out += ics(event(rrule = "FREQ=WEEKLY;INTERVAL=0;COUNT=5"))
        out += ics(event(rrule = "FREQ=DAILY;COUNT=10"))
        // EXDATE
        out += ics(event(rrule = "FREQ=WEEKLY;COUNT=16", exdate = "20261005T080000"))
        out += ics(event(rrule = "FREQ=WEEKLY;COUNT=16", exdate = "20261005T080000,20261012T080000"))
        // 缺字段
        out += ics(event(summary = null))
        out += ics(event(summary = "  "))
        out += ics(event(dtstart = null))
        out += ics(event(dtstart = null, rrule = "FREQ=WEEKLY;COUNT=4"))
        out += ics(event(dtend = null))
        // 时间不在节次内 / 边界
        out += ics(event(dtstart = "20260907T070000", dtend = "20260907T073000"))
        out += ics(event(dtstart = "20260907T120000", dtend = "20260907T123000"))
        out += ics(event(dtstart = "20260907T234500", dtend = "20260908T003000"))
        out += ics(event(dtstart = "20260907T075500", dtend = "20260907T080500"))
        out += ics(event(dtstart = "20260907T160000", dtend = "20260907T200000"))
        // 日期编码：只有日期 / 带 Z / 秒数缺失
        out += ics(event(dtstart = "20260907", dtend = "20260908"))
        out += ics(event(dtstart = "20260907T080000Z", dtend = "20260907T093500Z"))
        out += ics(event(dtstart = "20260907T0800", dtend = "20260907T0935"))
        out += ics(event(dtstart = "20261340T080000"))
        // 学期外
        out += ics(event(dtstart = "20250101T080000", dtend = "20250101T093000"))
        out += ics(event(dtstart = "20270101T080000", dtend = "20270101T093000"))
        // 描述/地点转义
        out += ics(event(description = "周次:1-16\\n教师:张伟"))
        out += ics(event(description = "·张伟"))
        out += ics(event(description = "周次·张伟"))
        out += ics(event(description = ""))
        out += ics(event(location = ""))
        out += ics(event(location = " 教三201 "))
        // 多事件 + 空 VCALENDAR + 缺 VEVENT
        out += ics(event(), event(summary = "大学英语", dtstart = "20260908T100000", dtend = "20260908T113500"))
        out += ics()
        out += "BEGIN:VCALENDAR\nEND:VCALENDAR"
        out += ""
        out += "随便一段文字"
        // 大小写
        out += "begin:vcalendar\nbegin:vevent\nsummary:小写\ndtstart:20260907T080000\nend:vevent\nend:vcalendar"
        return out
    }

    private fun build(label: String, sem: LocalDate, w: Int, maxSec: Int): TextParser =
        if (label == "legacy") LegacyIcsParser(sem, w, scheme, maxSec)
        else IcsParser(sem, w, scheme, maxSec)

    @Test
    fun `IcsParser 与旧实现完全一致`() {
        val inputs = corpus()
        assertTrue("语料太少：${inputs.size}", inputs.size >= 30)

        var n = 0
        val bad = ArrayList<String>()
        for (text in inputs) {
            for (sem in semesterStarts) for (w in weekCounts) for (maxSec in maxSections) {
                n++
                val old = build("legacy", sem, w, maxSec)
                val new = build("new", sem, w, maxSec)

                val ca = old.canParse(text)
                val cb = new.canParse(text)
                if (ca != cb) {
                    bad += "canParse(sem=$sem,w=$w): 旧=$ca 新=$cb  输入=${esc(text)}"
                    continue
                }
                if (!ca) continue
                val pa = old.parse(text)
                val pb = new.parse(text)
                if (pa != pb) bad += "parse(sem=$sem,w=$w,max=$maxSec)\n  输入=${esc(text)}\n${dump(pa, pb)}"
            }
        }
        if (bad.isNotEmpty()) {
            throw AssertionError("IcsParser 出现 ${bad.size}/${n} 处不一致：\n" + bad.take(4).joinToString("\n"))
        }
        println("[等价] IcsParser：$n 组输入全部一致")
    }

    private fun dump(a: ParsedSchedule, b: ParsedSchedule): String = buildString {
        append("  旧: drafts=${a.drafts.size}")
        a.drafts.forEach { append("\n      「${it.name}」${it.teacher}|${it.room}|day=${it.dayOfWeek}|" +
            "sec=${it.startSection}-${it.endSection}|weeks=${it.weeks}") }
        a.warnings.forEach { append("\n      warn(${it.index}) ${it.message}") }
        append("\n  新: drafts=${b.drafts.size}")
        b.drafts.forEach { append("\n      「${it.name}」${it.teacher}|${it.room}|day=${it.dayOfWeek}|" +
            "sec=${it.startSection}-${it.endSection}|weeks=${it.weeks}") }
        b.warnings.forEach { append("\n      warn(${it.index}) ${it.message}") }
    }

    private fun esc(s: String) = s.replace("\n", "\\n").replace("\r", "").take(160)
}
