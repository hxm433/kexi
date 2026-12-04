package com.kexi.timetable.importer.rule

import com.kexi.timetable.importer.Confidence
import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.FieldScore
import com.kexi.timetable.importer.FieldSource
import com.kexi.timetable.importer.dayIndexOf
import com.kexi.timetable.importer.parseWeeks
import com.kexi.timetable.importer.parser.sectionOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 规则包（JSON 数据化）与字段级置信度的守卫。
 *
 * 关键约束：默认值必须与历史上写死在 CellText 里的标签**逐字一致** ——
 * 差一个字，23 份 golden 的解析结果就会变。
 */
class RulePackTest {

    private fun assetText(name: String): String {
        val f = File("src/main/assets/rules/$name")
        assertTrue("规则包资产缺失：${f.absolutePath}", f.isFile)
        return f.readText(Charsets.UTF_8)
    }

    @Test
    fun `fromJson 解析 general 资产`() {
        val pack = RulePackRegistry.fromJson(assetText("general.json"))
        assertTrue("general.json 应当能解析", pack != null)
        assertEquals("general", pack!!.id)
        assertEquals(RulePack.DEFAULT_ROOM_TAGS, pack.roomTags)
        assertEquals(RulePack.DEFAULT_TEACHER_TAGS, pack.teacherTags)
        assertTrue("dayAliases 应被读出来", pack.dayAliases.isNotEmpty())
        assertEquals(1, pack.dayAliases["周一"])
        assertEquals(7, pack.dayAliases["星期日"])
    }

    @Test
    fun `fromJson 缺 id 返回 null`() {
        assertNull(RulePackRegistry.fromJson("{}"))
        assertNull(RulePackRegistry.fromJson(""))
        assertNull(RulePackRegistry.fromJson("not json"))
    }

    @Test
    fun `detect 按 headerHints 命中内置包`() {
        assertEquals(RulePack.ZHENGFANG, RulePackRegistry.detect("正方教务管理系统 学生课表"))
        assertEquals(RulePack.GENERAL, RulePackRegistry.detect("随便一段文字"))
    }

    @Test
    fun `默认标签与历史字面量完全一致`() {
        assertEquals(listOf("场地", "教室", "地点", "上课地点", "上课教室"), RulePack.DEFAULT_ROOM_TAGS)
        assertEquals(listOf("教师", "老师", "任课教师", "授课教师"), RulePack.DEFAULT_TEACHER_TAGS)
    }

    // ---------------- deriveConfidence ----------------

    private fun draft(
        name: String = "高等数学",
        scores: Map<DraftField, FieldScore> = emptyMap()
    ) = CourseDraft(
        name = name,
        dayOfWeek = 1,
        startSection = 1,
        endSection = 2,
        weeks = listOf(1),
        fieldScores = scores
    )

    @Test
    fun `课名空判红`() {
        assertEquals(Confidence.RED, draft(name = "").deriveConfidence())
        assertEquals(
            Confidence.RED,
            draft(name = "  ", scores = mapOf(DraftField.NAME to FieldScore(0.9f))).deriveConfidence()
        )
    }

    @Test
    fun `任一字段低于阈值判黄`() {
        val scores = mapOf(
            DraftField.NAME to FieldScore(0.9f, FieldSource.RULE_TAG),
            DraftField.TEACHER to FieldScore(0.55f, FieldSource.HEURISTIC)
        )
        assertEquals(Confidence.YELLOW, draft(scores = scores).deriveConfidence())
    }

    @Test
    fun `空 map 保持绿 不改变既有行为`() {
        assertEquals(Confidence.GREEN, draft().deriveConfidence())
    }

    // ---------------- 运行时接入：规则优先、原实现兜底 ----------------

    @Test
    fun `detect 按教务系统特征串命中强智与正方`() {
        assertEquals(RulePack.ZHENGFANG, RulePackRegistry.detect("正方教务管理系统 学生课表"))
        assertEquals(RulePack.QIANGZHI, RulePackRegistry.detect("强智科技 学生课表导出"))
        assertEquals(RulePack.GENERAL, RulePackRegistry.detect("高等数学 周一 1-2节 1-16周"))
    }

    @Test
    fun `GENERAL 的星期别名与旧 dayIndexOf 逐项等价`() {
        val samples = listOf(
            "周一", "周二", "周三", "周四", "周五", "周六", "周日",
            "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日",
            "礼拜一", "礼拜三", "礼拜天", "周天", "一", "天", "1", "6", "2026秋"
        )
        for (s in samples) {
            assertEquals("「$s」应等价", dayIndexOf(s), dayIndexOf(s, RulePack.GENERAL))
        }
    }

    @Test
    fun `自定义 pack 只加数据即可识别新星期写法`() {
        val pack = RulePack(id = "test", dayAliases = mapOf("礼拜三" to 3, "WED" to 3))
        assertEquals(3, dayIndexOf("礼拜三", pack))
        assertEquals(3, dayIndexOf("WED", pack))
        // 别名未覆盖的写法仍由原实现兜底
        assertEquals(4, dayIndexOf("周四", pack))
        assertEquals(7, dayIndexOf("星期天", pack))
    }

    @Test
    fun `自定义周次分隔符扩展能力而非替换`() {
        val pack = RulePack(id = "slash", weekSeparators = listOf("/"))
        // 旧实现不认 `/`：整串 1/2/3 不是一个数字 → null
        assertNull(parseWeeks("1/2/3", 25))
        assertEquals(listOf(1, 2, 3), parseWeeks("1/2/3", 25, pack))
        // 默认分隔符仍然生效（并集语义，不是替换）
        assertEquals(listOf(1, 2, 3), parseWeeks("1,2,3", 25, pack))
    }

    @Test
    fun `GENERAL 的节次写法与旧实现等价 且自定义写法可扩展`() {
        val samples = listOf("(1-2节)", "第3-4节", "5节", "第7节", "1-2", "正文")
        for (s in samples) {
            assertEquals("「$s」应等价", sectionOf(s), sectionOf(s, RulePack.GENERAL))
        }
        val pack = RulePack(
            id = "test-section",
            sectionPatterns = listOf("(\\d{1,2})\\s*[，,]\\s*(\\d{1,2})\\s*节")
        )
        assertEquals(1..2, sectionOf("1，2节", pack))
        // 规则包没覆盖的旧写法回落到原实现
        assertEquals(3..4, sectionOf("第3-4节", pack))
    }
}