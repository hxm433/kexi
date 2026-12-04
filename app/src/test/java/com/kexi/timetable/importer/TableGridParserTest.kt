package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.parser.GridExtract
import com.kexi.timetable.importer.parser.TableGridParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 表格解析（HTML / docx / OCR 网格的公共出口）。
 *
 * 断言的是**课程条数**和**关键字段** —— 改解析器时最先发现回归的地方。
 */
class TableGridParserTest {

    /** 时间列要映射成节次，必须有节次表 —— 没有就只能按行推断。 */
    private val scheme = SectionScheme(
        name = "默认", uniform = true, firstStartMinute = 8 * 60,
        sectionMinutes = 45, breakMinutes = 10, slotCount = 12
    )

    private fun parseHtml(name: String, withScheme: Boolean = false): ParsedSchedule {
        val grid = GridExtract.fromHtml(Fixtures.text(name))
        return TableGridParser(
            totalWeeks = 25,
            maxSection = 15,
            scheme = if (withScheme) scheme else null
        ).parse(grid)
    }

    @Test
    fun `教务 rowspan 表`() {
        val r = parseHtml("01_jiaowu_rowspan.html")
        assertEquals(15, r.drafts.size)
        assertTrue("应当没有红条", r.redCount == 0)
        // 换老师换教室要拆成两条，但课名一致
        val discrete = r.drafts.filter { it.name == "数据结构" }
        assertTrue(discrete.size >= 2)
    }

    @Test
    fun `一格多课`() {
        val r = parseHtml("02_jiaowu_multi_course.html")
        assertEquals(11, r.drafts.size)
        assertEquals(11, r.greenCount)

        val names = r.drafts.map { it.name }.toSet()
        assertTrue("缺军事理论：$names", names.contains("军事理论"))
        assertTrue("缺创新创业基础：$names", names.contains("创新创业基础"))
        assertTrue("缺大学化学：$names", names.contains("大学化学"))
        assertTrue("缺化学实验：$names", names.contains("化学实验"))

        // 离散数学两段：1-8 周与 9-16 周
        val ds = r.drafts.filter { it.name == "离散数学" }
        assertEquals(2, ds.size)
        assertEquals(1, ds[0].dayOfWeek)
        assertEquals(1, ds[0].startSection)
        assertEquals(2, ds[0].endSection)
    }

    @Test
    fun `节次逐行列出要合并成连堂`() {
        val r = parseHtml("04_html_dense_week.html")
        assertEquals(15, r.drafts.size)
        val math = r.drafts.first { it.name == "高等数学" }
        assertEquals(1, math.startSection)
        assertEquals(2, math.endSection)
    }

    @Test
    fun `节次列是时间区间`() {
        val r = parseHtml("03_html_time_rows.html", withScheme = true)
        assertTrue("应当解析出课程", r.drafts.isNotEmpty())
        // 时间列能映射成节次，不该全是单节
        assertTrue(r.drafts.any { it.endSection > it.startSection })
    }

    @Test
    fun `空表返回警告不崩`() {
        val r = TableGridParser().parse(emptyList())
        assertTrue(r.isEmpty)
        assertTrue(r.warnings.isNotEmpty())
    }

    @Test
    fun `不是课表的表格不硬凑`() {
        val grid = listOf(
            listOf("姓名", "年龄"),
            listOf("张三", "20")
        )
        val r = TableGridParser().parse(grid)
        assertTrue("没有星期表头就该返回空", r.isEmpty)
    }
}
