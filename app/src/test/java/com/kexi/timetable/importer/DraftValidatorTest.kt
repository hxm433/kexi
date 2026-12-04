package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.DraftValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 校验 + 置信度 + 词典纠错。 */
class DraftValidatorTest {

    private fun draft(
        name: String = "高等数学",
        day: Int = 1,
        start: Int = 1,
        end: Int = 2,
        weeks: List<Int> = (1..16).toList()
    ) = CourseDraft(
        name = name, dayOfWeek = day, startSection = start, endSection = end, weeks = weeks
    )

    private val v = DraftValidator(totalWeeks = 20, maxSection = 12)

    @Test
    fun `干净的草稿是绿条`() {
        val out = v.validate(listOf(draft()))
        assertEquals(Confidence.GREEN, out[0].confidence)
        assertTrue(out[0].issues.isEmpty())
    }

    @Test
    fun `节次越界会裁剪并降黄`() {
        val out = v.validate(listOf(draft(start = 10, end = 20)))
        assertEquals(Confidence.YELLOW, out[0].confidence)
        assertEquals(12, out[0].endSection)
        assertTrue(out[0].issues.any { it.contains("超出") })
    }

    @Test
    fun `起点就超出表体的条目直接丢掉而不是挪到第 12 节`() {
        val out = v.validate(listOf(draft(name = "节次越界", start = 20, end = 22)))
        assertTrue("20-22 无法定位，应该丢弃", out.isEmpty())
        assertTrue(v.droppedWarnings.any { it.contains("节次越界") })
    }

    @Test
    fun `起止倒置的条目也丢掉`() {
        val out = v.validate(listOf(draft(name = "倒序节次", start = 8, end = 7)))
        assertTrue(out.isEmpty())
        assertTrue(v.droppedWarnings.any { it.contains("倒序节次") })
    }

    @Test
    fun `完全重复的行只留一条`() {
        val out = v.validate(
            listOf(
                draft(name = "正常课程", day = 1, start = 1, end = 2),
                draft(name = "正常课程", day = 1, start = 1, end = 2)
            )
        )
        assertEquals(1, out.size)
    }

    @Test
    fun `周次为空按全部周补`() {
        val out = v.validate(listOf(draft(weeks = emptyList())))
        assertEquals(Confidence.YELLOW, out[0].confidence)
        assertEquals((1..20).toList(), out[0].weeks)
    }

    @Test
    fun `周次超出学期会被裁掉`() {
        val out = v.validate(listOf(draft(weeks = (1..30).toList())))
        assertEquals(Confidence.YELLOW, out[0].confidence)
        assertTrue(out[0].weeks.all { it <= 20 })
    }

    @Test
    fun `课名为空是红条`() {
        val out = v.validate(listOf(draft(name = "")))
        assertEquals(Confidence.RED, out[0].confidence)
        assertEquals("(待补课名)", out[0].name)
    }

    @Test
    fun `时间重叠会互相点名`() {
        val out = v.validate(
            listOf(
                draft(name = "高等数学", day = 1, start = 1, end = 2),
                draft(name = "大学物理", day = 1, start = 2, end = 3)
            )
        )
        assertTrue(out[0].issues.any { it.contains("大学物理") })
        assertTrue(out[1].issues.any { it.contains("高等数学") })
    }

    @Test
    fun `周次不相交就不算重叠`() {
        val out = v.validate(
            listOf(
                draft(name = "A", day = 1, start = 1, end = 2, weeks = listOf(1, 2, 3)),
                draft(name = "B", day = 1, start = 1, end = 2, weeks = listOf(4, 5, 6))
            )
        )
        assertTrue(out.all { it.confidence == Confidence.GREEN })
    }

    @Test
    fun `课名词典纠错`() {
        val dict = DraftValidator(totalWeeks = 20, maxSection = 12, dictionary = listOf("高等数学"))
        val out = dict.validate(listOf(draft(name = "高等教学")))
        assertEquals("高等数学", out[0].name)
        assertTrue(out[0].issues.any { it.contains("纠正") })
    }

    @Test
    fun `教室字段串位会被点名`() {
        val d = draft().copy(room = "教师:张伟")
        val out = v.validate(listOf(d))
        assertEquals(Confidence.YELLOW, out[0].confidence)
    }

    @Test
    fun `周次间隔突变会被点名`() {
        val out = v.validate(listOf(draft(weeks = listOf(1, 2, 3, 7, 11))))
        assertTrue(out[0].issues.any { it.contains("不规则") })
    }
}
