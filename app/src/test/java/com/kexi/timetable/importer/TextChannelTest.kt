package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.parser.ChineseCsvParser
import com.kexi.timetable.importer.parser.CsvParser
import com.kexi.timetable.importer.parser.IcsParser
import com.kexi.timetable.importer.parser.ShareTextParser
import com.kexi.timetable.importer.parser.WakeUpCsvParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 文本类通道：分享文本 / WakeUp CSV / 中文 CSV / 通用 CSV / ICS。 */
class TextChannelTest {

    private val scheme = SectionScheme(
        name = "默认", uniform = true, firstStartMinute = 8 * 60,
        sectionMinutes = 45, breakMinutes = 10, slotCount = 12
    )

    @Test
    fun `分享文本 七段`() {
        val p = ShareTextParser(25)
        val text = Fixtures.text("17_share_text.txt")
        assertTrue(p.canParse(text))
        val r = p.parse(text)
        assertEquals(6, r.drafts.size)
        val first = r.drafts.first()
        assertEquals("高等数学", first.name)
        assertEquals("张伟", first.teacher)
        assertEquals("教三201", first.room)
        assertEquals(1, first.dayOfWeek)
    }

    @Test
    fun `分享文本 坏行跳过但保留警告`() {
        val p = ShareTextParser(25)
        val r = p.parse("高等数学|张伟|教三201|1|1|2|1-16\n坏行|只有三段\n")
        assertEquals(1, r.drafts.size)
        assertEquals(1, r.warnings.size)
    }

    @Test
    fun `WakeUp CSV`() {
        val p = WakeUpCsvParser(25)
        val text = Fixtures.text("05_csv_wakeup.csv")
        assertTrue(p.canParse(text))
        val r = p.parse(text)
        assertEquals(9, r.drafts.size)
        assertEquals(9, r.greenCount)
    }

    @Test
    fun `中文表头 CSV 节次合并成一列`() {
        val p = ChineseCsvParser(25)
        val text = Fixtures.text("16_csv_semicolon_cn.csv")
        assertTrue(p.canParse(text))
        val r = p.parse(text)
        assertEquals(4, r.drafts.size)
        val sport = r.drafts.first { it.name.contains("体育") }
        // 1-16双 → 偶数周
        assertTrue(sport.weeks.all { it % 2 == 0 })
    }

    @Test
    fun `最简中文 CSV`() {
        val p = ChineseCsvParser(25)
        val r = p.parse(Fixtures.text("07_csv_minimal.csv"))
        assertEquals(3, r.drafts.size)
        assertEquals("线性代数", r.drafts.first().name)
    }

    @Test
    fun `英文表头 CSV`() {
        val p = CsvParser(25)
        val text = "name,teacher,room,day,start,end,weeks\n高等数学,周明,逸夫楼201,1,1,2,1-16"
        assertTrue(p.canParse(text))
        val r = p.parse(text)
        assertEquals(1, r.drafts.size)
        assertEquals("高等数学", r.drafts[0].name)
        assertEquals(1..2, r.drafts[0].startSection..r.drafts[0].endSection)
    }

    @Test
    fun `WakeUp CSV 的识别条件不能误伤通用 CSV`() {
        val wake = WakeUpCsvParser(25)
        assertFalse(wake.canParse("name,day,start,end,weeks\n高数,1,1,2,1-16"))
    }

    @Test
    fun `ICS 展开 RRULE`() {
        val p = IcsParser(LocalDate.of(2026, 9, 1), 20, scheme, 12)
        val text = Fixtures.text("09_ics_rrule.ics")
        assertTrue(p.canParse(text))
        val r = p.parse(text)
        assertEquals(3, r.drafts.size)
        // 有重复规则的事件应当展开成多周
        assertTrue(r.drafts.any { it.weeks.size > 1 })
    }
}
