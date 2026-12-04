package com.kexi.timetable.importer.stitch

import com.kexi.timetable.importer.Confidence
import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.ParsedSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 多张截图的结构化合并。
 *
 * 去重键 = (课名, 星期, 起始节次)。三条规则各自对应一个真实场景：
 * 重复截图、单双周分段、两张图对同一门课写出了不同的教室。
 */
class DraftMergerTest {

    /** 与 ImportRepository.SOURCE_OCR_IMG 同值；用字面量避免测试期加载 Android 类。 */
    private val sourceOcrImg = "OCR_IMG"

    private fun draft(
        name: String = "高等数学",
        day: Int = 1,
        start: Int = 1,
        end: Int = 2,
        weeks: List<Int> = (1..16).toList(),
        room: String = "2-110",
        teacher: String = "张伟"
    ) = CourseDraft(
        name = name,
        teacher = teacher,
        room = room,
        dayOfWeek = day,
        startSection = start,
        endSection = end,
        weeks = weeks
    )

    private fun schedule(vararg drafts: CourseDraft) =
        ParsedSchedule(drafts = drafts.toList(), source = sourceOcrImg)

    @Test
    fun `同键同周次只保留一条`() {
        val merged = DraftMerger.merge(
            listOf(schedule(draft()), schedule(draft()))
        )
        assertEquals(1, merged.drafts.size)
        assertEquals("高等数学", merged.drafts.single().name)
    }

    @Test
    fun `同键不同周次合并为并集`() {
        val merged = DraftMerger.merge(
            listOf(
                schedule(draft(weeks = (1..8).toList())),
                schedule(draft(weeks = (9..16).toList()))
            )
        )
        assertEquals(1, merged.drafts.size)
        assertEquals((1..16).toList(), merged.drafts.single().weeks)
    }

    @Test
    fun `同键不同教室降级为 YELLOW 并记录多来源差异`() {
        val merged = DraftMerger.merge(
            listOf(
                schedule(draft(room = "2-110")),
                schedule(draft(room = "2-210"))
            )
        )
        val d = merged.drafts.single()
        assertEquals(Confidence.YELLOW, d.confidence)
        // 保留先出现的非空值，差异必须留给人工确认，不能静默丢弃
        assertEquals("2-110", d.room)
        assertTrue(
            "issues=${d.issues}",
            d.issues.any { it.contains("多来源差异") && it.contains("2-110") && it.contains("2-210") }
        )
    }

    @Test
    fun `同键不同教师同样降级并保留先出现的值`() {
        val merged = DraftMerger.merge(
            listOf(schedule(draft(teacher = "张伟")), schedule(draft(teacher = "李娜")))
        )
        val d = merged.drafts.single()
        assertEquals(Confidence.YELLOW, d.confidence)
        assertEquals("张伟", d.teacher)
        assertTrue(d.issues.any { it.contains("多来源差异") && it.contains("教师") })
    }

    @Test
    fun `多张图的警告带来源前缀`() {
        val first = schedule(draft()).copy(
            warnings = listOf(com.kexi.timetable.importer.DraftWarning(0, "第 1 行有问题"))
        )
        val second = schedule(draft(name = "线性代数")).copy(
            warnings = listOf(com.kexi.timetable.importer.DraftWarning(0, "第 2 行有问题"))
        )
        val merged = DraftMerger.merge(listOf(first, second))
        assertEquals(2, merged.warnings.size)
        assertTrue(merged.warnings[0].message.startsWith("第 1 张："))
        assertTrue(merged.warnings[1].message.startsWith("第 2 张："))
    }
}