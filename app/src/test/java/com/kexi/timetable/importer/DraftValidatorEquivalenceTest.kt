package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.DraftValidator
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Random

/**
 * `DraftValidator` 的双实现对照（行为等价重写 · P2-f）。
 *
 * 这个类不产出解析结果，它决定**哪些草稿能进课表、置信度是绿是黄是红、文案怎么说**。
 * 用户在校对页看到的每一行都经过它，所以「等价」在这里的含义是：
 * 同样的输入 → 同样的草稿列表（含裁剪后的节次/周次、issues 文案、置信度、勾选状态）+ 同样的丢弃告警。
 *
 * 语料覆盖 8 条规则各自的触发与不触发，以及规则之间的相互影响（例如
 * 「先纠错再判课名缺失」「先裁剪再判重叠」）。
 */
class DraftValidatorEquivalenceTest {

    private val weeksMatrix = listOf(16, 20)
    private val maxMatrix = listOf(12, 15)

    private val dictionary = listOf("高等数学", "大学英语", "数据结构", "大学物理", "体育")

    private fun drafts(): List<List<CourseDraft>> {
        val out = ArrayList<List<CourseDraft>>()

        fun d(name: String = "高等数学", day: Int = 1, s: Int = 1, e: Int = 2,
              weeks: List<Int> = (1..16).toList(), room: String = "", teacher: String = "",
              issues: List<String> = emptyList(), conf: Confidence = Confidence.GREEN): CourseDraft =
            CourseDraft(name, teacher, room, day, s, e, weeks, conf, issues, false)

        // 空的
        out.add(emptyList())
        // 单条正常
        out += listOf(d())
        // 规则 1：词典纠错（距离 1）
        out += listOf(d(name = "高等数学学"))
        out += listOf(d(name = "高等数"))
        out += listOf(d(name = "大学英语语"))
        // 距离过大 → 不纠
        out += listOf(d(name = "体育课"))
        out += listOf(d(name = "完全无关的课名"))
        // 两个候选打平 → 不纠（构造同距离双命中）
        out += listOf(d(name = "大学数"))
        // 空词典
        // 规则 7：课名缺失
        out += listOf(d(name = ""))
        out += listOf(d(name = "   "))
        // 规则 2：节次越界 —— 起点超界 / 倒置 / 尾部超界
        out += listOf(d(s = 13, e = 14))
        out += listOf(d(s = 0, e = 2))
        out += listOf(d(s = 3, e = 1))
        out += listOf(d(s = 11, e = 20))
        out += listOf(d(s = 1, e = 40))
        // 规则 3：周次为空
        out += listOf(d(weeks = emptyList()))
        // 规则 4：周次越界
        out += listOf(d(weeks = listOf(1, 30, 40)))
        out += listOf(d(weeks = listOf(0, 1, 2)))
        out += listOf(d(weeks = listOf(30, 40)))
        // 规则 5：周次不规则（1,2,3,5,7）
        out += listOf(d(weeks = listOf(1, 2, 3, 5, 7)))
        out += listOf(d(weeks = listOf(1, 3, 5, 7, 9)))
        out += listOf(d(weeks = listOf(1, 2, 3, 4)))
        out += listOf(d(weeks = listOf(1, 2, 3, 4, 5, 6, 7, 8)))
        // 规则 6：教室串位
        out += listOf(d(room = "教师:张伟"))
        out += listOf(d(room = "校区:东区"))
        out += listOf(d(room = "教学班:01"))
        out += listOf(d(room = "教三201"))
        // 规则 8：重叠
        out.add(listOf(d(name = "高等数学", day = 1, s = 1, e = 2),
                      d(name = "大学英语", day = 1, s = 2, e = 3)))
        out += listOf(d(name = "高等数学", day = 1, s = 1, e = 2),
                      d(name = "大学英语", day = 2, s = 1, e = 2))
        out += listOf(d(name = "高等数学", day = 1, s = 1, e = 2, weeks = listOf(1, 2)),
                      d(name = "大学英语", day = 1, s = 1, e = 2, weeks = listOf(3, 4)))
        // 三条互相重叠
        out += listOf(d(name = "A课", day = 1, s = 1, e = 3),
                      d(name = "B课", day = 1, s = 2, e = 4),
                      d(name = "C课", day = 1, s = 4, e = 5))
        // 去重（同课同天同节次同周次）
        out += listOf(d(), d())
        out += listOf(d(room = "教三201"), d(room = "教三305"))
        // 已带 issues 再叠加
        out += listOf(d(name = "高等数学学", weeks = listOf(1, 2, 3, 5, 7),
                        issues = listOf("原有疑点"), room = "教师:张伟"))
        // 全部规则一起上
        out.add(listOf(
            d(name = "高等数学学", s = 1, e = 20, weeks = listOf(1, 2, 3, 5, 7), room = "教师:张伟"),
            d(name = "", s = 1, e = 2),
            d(name = "大学英语", day = 1, s = 1, e = 2)
        ))

        // 生成式：随机组合
        val rnd = Random(77)
        val names = listOf("", "高等数学", "高等数学学", "大学英语", "数据结构", "完全无关")
        val secs = listOf(0, 1, 3, 11, 13, 20)
        val rooms = listOf("", "教三201", "教师:张伟", "校区:东区")
        val weekPool = listOf(
            emptyList(), listOf(1, 16), listOf(1, 2, 3, 5, 7), listOf(1, 30), listOf(0, 1)
        )
        repeat(120) {
            val n = 1 + rnd.nextInt(3)
            out.add((0 until n).map {
                val s = secs[rnd.nextInt(secs.size)]
                d(
                    name = names[rnd.nextInt(names.size)],
                    day = 1 + rnd.nextInt(5),
                    s = s,
                    e = s + rnd.nextInt(3),
                    weeks = weekPool[rnd.nextInt(weekPool.size)],
                    room = rooms[rnd.nextInt(rooms.size)]
                )
            })
        }
        return out
    }

    @Test
    fun `DraftValidator 与旧实现完全一致`() {
        val cases = drafts()
        var n = 0
        val bad = ArrayList<String>()

        for (case in cases) {
            for (totalWeeks in weeksMatrix) for (maxSection in maxMatrix) for (dict in listOf(dictionary, emptyList())) {
                n++
                val old = LegacyDraftValidator(totalWeeks, maxSection, dict)
                val new = DraftValidator(totalWeeks, maxSection, dict)
                val a = old.validate(case)
                val b = new.validate(case)
                if (a != b) bad += "w=$totalWeeks max=$maxSection dict=${dict.size}\n" +
                    "  输入=${case}\n${dump(a, b)}"
                // droppedWarnings 是另一个对外可见产物（导入告警里要用）
                if (old.droppedWarnings != new.droppedWarnings) {
                    bad += "dropped 不一致\n  旧=${old.droppedWarnings}\n  新=${new.droppedWarnings}"
                }
            }
        }
        if (bad.isNotEmpty()) {
            throw AssertionError("DraftValidator 出现 ${bad.size}/$n 处不一致：\n" + bad.take(3).joinToString("\n"))
        }
        println("[等价] DraftValidator：$n 组输入全部一致")
    }

    private fun dump(a: List<CourseDraft>, b: List<CourseDraft>) = buildString {
        append("  旧(${a.size}):")
        a.forEach { append("\n    「${it.name}」${it.startSection}-${it.endSection} w=${it.weeks} " +
            "${it.confidence} sel=${it.selected} issues=${it.issues}") }
        append("\n  新(${b.size}):")
        b.forEach { append("\n    「${it.name}」${it.startSection}-${it.endSection} w=${it.weeks} " +
            "${it.confidence} sel=${it.selected} issues=${it.issues}") }
    }

    @Test
    fun `真实样本解析结果过校验后与旧实现一致`() {
        // 端到端：真样本 → 解析 → 校验，整链一起比（校验器对真实数据的裁剪行为）
        val bad = ArrayList<String>()
        var n = 0
        for (name in Fixtures.names()) {
            if (name.substringAfterLast('.', "").lowercase() !in
                setOf("html", "htm", "txt", "csv", "tsv", "ics")
            ) continue
            val text = Fixtures.text(name)
            val parsed = try {
                com.kexi.timetable.importer.parser.SemanticListParser(20).takeIf { it.canParse(text) }
                    ?.parse(text) ?: continue
            } catch (e: Exception) {
                continue
            }
            for (maxSection in maxMatrix) {
                n++
                val a = LegacyDraftValidator(20, maxSection, dictionary).validate(parsed.drafts)
                val b = DraftValidator(20, maxSection, dictionary).validate(parsed.drafts)
                if (a != b) bad += "$name max=$maxSection\n${dump(a, b)}"
            }
        }
        if (bad.isNotEmpty()) throw AssertionError("端到端校验不一致：\n" + bad.take(2).joinToString("\n"))
        assertTrue("没有可用的端到端样本", n > 0)
        println("[等价] 端到端校验：$n 组一致（${LocalDate.now().year} 年基线）")
    }
}
