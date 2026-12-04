package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.ChineseCsvParser
import com.kexi.timetable.importer.parser.WakeUpCsvParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全角分号分隔的 CSV 必须能解析（回归守卫）。
 *
 * 这是从 `docs/代码质量审查/01-审查报告.md` §4 C1 收口的缺陷：
 * `ChineseCsvParser` 的表头分隔符判定**检测了全角 `；` 却固定返回半角 `;`**，
 * 于是「课程名称；星期；节次」这种中文输入法下最常见的形态被当成一整列，
 * `Header.find("星期")` 找不到 → 整份文件解析为空（用户看到「没有解析出课程」）。
 *
 * 为什么不能用 `CsvParsersEquivalenceTest` 守：那个测试只比对「新旧实现是否等价」。
 * 当时旧实现（`LegacyCsvParsers`）有**同一个错误**，两者「错得一致」所以测试通过。
 * 实测变异验证：把修复回退后对照测试仍然通过 → 它无法捕获此类缺陷。
 * 因此必须有一个直接断言「解析出了什么」的测试。
 */
class FullWidthDelimiterTest {

    private val totalWeeks = 20

    /** 中文输入法下最典型的全角分号表头。 */
    private val fullWidthSemicolon =
        "课程名称；星期；节次；教师；地点；周次\n" +
            "高等数学；周一；1-2；张伟；教三201；1-16\n" +
            "大学英语；3；3-4；李娜；A301；1-8"

    @Test
    fun `全角分号分隔的 CSV 能解析出课程`() {
        val parser = ChineseCsvParser(totalWeeks)
        assertTrue("应当被识别为中文课程表", parser.canParse(fullWidthSemicolon))

        val r = parser.parse(fullWidthSemicolon)
        assertEquals("应解析出 2 门课，实际 ${r.drafts.size} 门（全角分号未能切开？）", 2, r.drafts.size)

        val math = r.drafts[0]
        assertEquals("高等数学", math.name)
        assertEquals(1, math.dayOfWeek)
        assertEquals(1, math.startSection)
        assertEquals(2, math.endSection)
        assertEquals("张伟", math.teacher)
        assertEquals("教三201", math.room)

        val english = r.drafts[1]
        assertEquals("大学英语", english.name)
        assertEquals(3, english.dayOfWeek)
        assertEquals(3, english.startSection)
        assertEquals(4, english.endSection)
        assertEquals("A301", english.room)
    }

    /** 半角分号仍必须正常工作（防止修全角时破坏半角）。 */
    @Test
    fun `半角分号分隔的 CSV 仍然能解析`() {
        val halfWidth =
            "课程名称;星期;节次;教师;地点;周次\n" +
                "高等数学;周一;1-2;张伟;教三201;1-16"
        val r = ChineseCsvParser(totalWeeks).parse(halfWidth)
        assertEquals(1, r.drafts.size)
        assertEquals("高等数学", r.drafts[0].name)
    }

    /** 逗号与制表符不受影响。 */
    @Test
    fun `逗号与制表符分隔仍然能解析`() {
        val comma = "课程名称,星期,节次,教师,地点,周次\n高等数学,周一,1-2,张伟,教三201,1-16"
        val tab = "课程名称\t星期\t节次\t教师\t地点\t周次\n高等数学\t周一\t1-2\t张伟\t教三201\t1-16"
        assertEquals(1, ChineseCsvParser(totalWeeks).parse(comma).drafts.size)
        assertEquals(1, ChineseCsvParser(totalWeeks).parse(tab).drafts.size)
    }

    // ---------------- WakeUpCsvParser 的全角分号（同类缺陷） ----------------

    /**
     * WakeUp 格式的表头也可能用全角分号（中文输入法、WPS 另存）。
     *
     * 原实现靠 `content.contains("课程名称;星期")` 匹配精确串，全角分号匹配不上
     * 就落到逗号分支 —— 实测 3 列被切成 1 列，随后 `indexOf("开始节数")` 返回 -1，
     * 报「缺列」而整份文件导入失败。
     */
    @Test
    fun `WakeUp 格式的全角分号能解析`() {
        val text = "课程名称；星期；开始节数；结束节数；老师；地点；周数\n" +
            "高等数学；周一；1；2；张伟；教三201；1-16"
        val p = WakeUpCsvParser(totalWeeks)
        assertTrue("应被识别为 WakeUp 格式", p.canParse(text))
        val r = p.parse(text)
        assertEquals("应解析出 1 门课，实际 ${r.drafts.size} 门", 1, r.drafts.size)
        assertEquals("高等数学", r.drafts[0].name)
        assertEquals(1, r.drafts[0].startSection)
        assertEquals(2, r.drafts[0].endSection)
    }

    @Test
    fun `WakeUp 格式的半角分号与制表符仍然正常`() {
        val half = "课程名称;星期;开始节数;结束节数\n高等数学;周一;1;2"
        val tab = "课程名称\t星期\t开始节数\t结束节数\n高等数学\t周一\t1\t2"
        assertEquals(1, WakeUpCsvParser(totalWeeks).parse(half).drafts.size)
        assertEquals(1, WakeUpCsvParser(totalWeeks).parse(tab).drafts.size)
    }

}