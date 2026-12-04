package com.kexi.timetable.importer.parser

import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.FieldSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通用字段打分器的形态判据 + 一条「解析器真的接上了」的覆盖性断言。
 *
 * 前者锁住「不看供应商、只看值像不像」的规则本身；
 * 后者防止打分器写完却没人调用（空 map → deriveConfidence 直接返回 GREEN，等于没有 HITL）。
 */
class GenericFieldScorerTest {

    @Test
    fun `教室编号 2-210 按数字区间判为语法命中`() {
        val s = GenericFieldScorer.fromText("2-210", DraftField.ROOM)
        assertTrue("教室编号应有强证据，实得 ${s.score}", s.score >= 0.8f)
        assertEquals(FieldSource.HEURISTIC, s.source)
    }

    @Test
    fun `张老师 结尾职称视为显式声明`() {
        val s = GenericFieldScorer.fromText("张老师", DraftField.TEACHER)
        assertEquals(FieldSource.RULE_TAG, s.source)
        assertTrue("显式标签应给到 0.9 以上，实得 ${s.score}", s.score >= 0.9f)
    }

    @Test
    fun `空值没有证据 一律推断分`() {
        val s = GenericFieldScorer.fromText("", DraftField.NAME)
        assertEquals(0.5f, s.score, 0.0001f)
        assertEquals(FieldSource.INFERRED, s.source)
    }

    @Test
    fun `1-16周 按周次语法命中`() {
        val s = GenericFieldScorer.fromText("1-16周", DraftField.WEEKS)
        assertTrue("周次表达式应命中语法规则，实得 ${s.score}", s.score >= 0.8f)
        assertEquals(FieldSource.HEURISTIC, s.source)
    }

    @Test
    fun `分享文本解析器产出的草稿至少覆盖三个字段`() {
        // 与既有样本 17_share_text 首行一致，不新增测试资源
        val schedule = ShareTextParser().parse("高等数学|张伟|教三201|1|1|2|1-16")
        assertEquals(1, schedule.drafts.size)

        val scores = schedule.drafts[0].fieldScores
        assertTrue("字段分至少应覆盖 3 个，实得 ${scores.keys}", scores.size >= 3)
        // 这四项是固定列定位得来的，缺任何一项都说明打分没真正接到解析结果上
        assertTrue("缺少课名分数：${scores.keys}", scores.containsKey(DraftField.NAME))
        assertTrue("缺少星期分数：${scores.keys}", scores.containsKey(DraftField.DAY))
        assertTrue("缺少节次分数：${scores.keys}", scores.containsKey(DraftField.SECTIONS))
        assertTrue("缺少周次分数：${scores.keys}", scores.containsKey(DraftField.WEEKS))
    }
}