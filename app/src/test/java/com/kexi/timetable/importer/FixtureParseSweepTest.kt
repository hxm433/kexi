package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.parser.ChineseCsvParser
import com.kexi.timetable.importer.parser.CsvParser
import com.kexi.timetable.importer.parser.DocxParser
import com.kexi.timetable.importer.parser.DraftValidator
import com.kexi.timetable.importer.parser.HtmlTableParser
import com.kexi.timetable.importer.parser.IcsParser
import com.kexi.timetable.importer.parser.SemanticListParser
import com.kexi.timetable.importer.parser.ShareTextParser
import com.kexi.timetable.importer.parser.WakeUpCsvParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 全部导入样本的字段对齐回归。
 *
 * 「解析准确完整、字段对齐、无错位或遗漏」不能只靠人工看截图：这里把每个样本
 * 都过一遍真实解析链，再逐条检查**写入数据库的字段**是否成立 ——
 * 课名非空、星期 1..7、节次 1..maxSection 且 start ≤ end、周次落在学期范围内。
 *
 * 任何一条越界，都是用户课表上「课跑到别的列 / 少了一节课」的根因。
 */
class FixtureParseSweepTest {

    private val totalWeeks = 20
    private val maxSection = 12
    private val scheme = SectionScheme(
        name = "默认", uniform = true, firstStartMinute = 8 * 60,
        sectionMinutes = 45, breakMinutes = 10, slotCount = maxSection
    )

    /** 与 ImportRepository.parseTextContent + finalize 的判定顺序保持一致（含越界丢弃）。 */
    private fun parseText(name: String): ParsedSchedule? {
        val text = Fixtures.text(name)
        if (text.contains("BEGIN:VCALENDAR", ignoreCase = true)) {
            return IcsParser(LocalDate.of(2026, 9, 7), totalWeeks, scheme, maxSection)
                .parse(text).validated()
        }
        val trimmed = text.trimStart().removePrefix("\uFEFF")
        if (trimmed.startsWith("<") || text.contains("<table", ignoreCase = true)) {
            val r = HtmlTableParser(totalWeeks, maxSection, scheme).parse(text)
            if (!r.isEmpty) return r.validated()
        }
        val chain = listOf(
            ShareTextParser(totalWeeks),
            WakeUpCsvParser(totalWeeks),
            ChineseCsvParser(totalWeeks),
            CsvParser(totalWeeks),
            SemanticListParser(totalWeeks)
        )
        for (p in chain) {
            if (!p.canParse(text)) continue
            val r = p.parse(text)
            if (!r.isEmpty) return r.validated()
        }
        return null
    }

    /** 落库前一定过 DraftValidator：越界条目在这里被丢弃，和线上一致。 */
    private fun ParsedSchedule.validated(): ParsedSchedule =
        copy(drafts = DraftValidator(totalWeeks, maxSection).validate(drafts))

    private fun assertAligned(source: String, drafts: List<CourseDraft>) {
        assertTrue("$source 没解析出任何课程", drafts.isNotEmpty())
        drafts.forEach { d ->
            assertTrue("$source 课名为空", d.name.isNotBlank())
            assertTrue("$source 课名像元数据：${d.name}", d.name.any { it in '\u4e00'..'\u9fff' })
            assertTrue("$source 星期越界：${d.name} day=${d.dayOfWeek}", d.dayOfWeek in 1..7)
            assertTrue(
                "$source 节次越界：${d.name} ${d.startSection}-${d.endSection}",
                d.startSection in 1..maxSection &&
                    d.endSection in d.startSection..maxSection
            )
            assertTrue("$source 周次为空：${d.name}", d.weeks.isNotEmpty())
            assertTrue(
                "$source 周次越界：${d.name} ${d.weeks.min()}-${d.weeks.max()}",
                d.weeks.all { it in 1..totalWeeks }
            )
            // 字段串位最典型的症状：课名变成「08:00」「1-2」这种
            assertFalse(
                "$source 课名被时间/数字占了：${d.name}",
                d.name.trim().matches(Regex("^[0-9:\\-–—\\s]+$"))
            )
        }
    }

    @Test
    fun `文本类样本字段全部对齐`() {
        val textFixtures = Fixtures.names().filter {
            val e = it.substringAfterLast('.', "").lowercase()
            e in setOf("html", "htm", "txt", "csv", "tsv", "ics")
        }
        assertTrue("没有找到文本样本", textFixtures.size >= 10)

        val skipped = ArrayList<String>()
        for (name in textFixtures) {
            val r = parseText(name)
            if (r == null) {
                skipped += name
                continue
            }
            assertAligned(name, r.drafts)
        }
        // 剩余导入方式的样本必须全部能读：整份被拒说明解析链退化了
        assertTrue("样本解析失败：$skipped", skipped.isEmpty())
    }

    @Test
    fun `docx 样本字段全部对齐`() {
        for (name in listOf("10_docx_merge.docx", "11_docx_plain.docx")) {
            if (!Fixtures.exists(name)) continue
            val r = DocxParser(totalWeeks, maxSection, scheme).parse(Fixtures.bytes(name)).validated()
            assertAligned(name, r.drafts)
        }
    }

    @Test
    fun `语义文本与 OCR 风格样本字段对齐`() {
        val list = parseText("20_semantic_list.txt")
        assertNotNull("语义列表样本没解析出来", list)
        val names = list!!.drafts.map { it.name }.toSet()
        assertTrue("缺高等数学：$names", names.any { it.contains("高等数学") })
        assertTrue("缺大学英语：$names", names.any { it.contains("大学英语") })
        assertTrue("缺大学体育：$names", names.any { it.contains("大学体育") })
        val math = list.drafts.first { it.name.contains("高等数学") }
        assertEquals(1, math.dayOfWeek)
        assertEquals(1, math.startSection)
        assertEquals(2, math.endSection)
        assertEquals("教三201", math.room)

        val ocr = parseText("21_semantic_ocr_ish.txt")
        assertNotNull("OCR 风格样本没解析出来", ocr)
        val ocrNames = ocr!!.drafts.map { it.name }.toSet()
        assertTrue("缺高等数学：$ocrNames", ocrNames.contains("高等数学"))
        assertTrue("缺大学物理：$ocrNames", ocrNames.contains("大学物理"))
        assertTrue("缺中国近现代史纲要：$ocrNames", ocrNames.contains("中国近现代史纲要"))
        val physics = ocr.drafts.first { it.name == "大学物理" }
        assertEquals(1, physics.dayOfWeek)
        assertEquals(3, physics.startSection)
        assertEquals(4, physics.endSection)
        assertEquals("1-211", physics.room)
        assertEquals("王兴豪", physics.teacher)
    }

    @Test
    fun `分享文本四门课字段完全对齐`() {
        val r = parseText("17_share_text.txt")
        assertNotNull(r)
        val drafts = r!!.drafts
        assertEquals(6, drafts.size)
        assertEquals(setOf("高等数学", "大学英语", "数据结构", "体育(篮球)"), drafts.map { it.name }.toSet())
        // 高数两段（周一 1-2 / 周三 3-4），大英两段（1-8 周与 9-16 周）
        val math = drafts.filter { it.name == "高等数学" }.sortedBy { it.dayOfWeek }
        assertEquals(listOf(1, 3), math.map { it.dayOfWeek })
        assertEquals(listOf(1, 3), math.map { it.startSection })
        val english = drafts.filter { it.name == "大学英语" }
        assertEquals(2, english.size)
        assertTrue(english.all { it.dayOfWeek == 2 && it.startSection == 1 && it.endSection == 2 })
    }
}
