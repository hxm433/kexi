package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.SemanticListParser
import com.kexi.timetable.importer.parser.ShareTextParser
import com.kexi.timetable.importer.parser.TextParser
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * 两个文本解析器的双实现对照（行为等价重写 · P2-e）。
 *
 * 这两个是「无表头」解析：`ShareTextParser` 靠 `|` 固定列，`SemanticListParser`
 * 靠「周一 / 第1-2节 / 1-16周」这类语义标记 + 分块。它们的结果直接决定
 * 用户从微信/网页粘贴进来的课表长什么样，所以逐字段比。
 */
class TextParsersEquivalenceTest {

    private val weeksMatrix = listOf(16, 20, 25)

    // ---------------- 语料：分享文本 ----------------

    private val names = listOf("高等数学", "大学英语", "体育(篮球)", "a", "")
    private val teachers = listOf("张伟", "", "童怀水", "John Smith")
    private val rooms = listOf("教三201", "", "A301", "线上")
    private val dayCells = listOf("1", "7", "8", "0", "", "x", "周一")
    private val secCells = listOf("1", "3", "", "x", "13")
    private val weekCells = listOf("1-16", "1-8", "", "x", "1,3,5", "单周")

    private fun shareCorpus(): List<String> {
        val out = ArrayList<String>()
        out += "高等数学|张伟|教三201|1|1|2|1-16"
        out += "高等数学|张伟|教三201|1|1|2|1-16\n大学英语|李娜|外语楼B203|2|3|4|1-8"
        out += "只有两段|a"
        out += "|||1|1|2|1-16"
        out += "高数|||8|1|2|1-16"
        out += "高数|||1|x|2|1-16"
        out += "高数|||1|1||"
        out += "高数|张伟|教三201|1|1|2"
        out += "高数|张伟|教三201|1|1|2|x"
        out += "a|b|c|1|1|2|1-16"
        out += "  \n\n 高数|张伟|教三201|1|1|2|1-16 \n"
        out += "第一行不是竖线\n高数|张伟|教三201|1|1|2|1-16"
        out += "高数|张伟|教三201|1|1|2|1-16\r\n大学英语|李娜|外语楼|2|3|4|1-8\r\n"

        val rnd = Random(11)
        repeat(40) {
            val n = 1 + rnd.nextInt(4)               // 1..4 行
            out += (0 until n).joinToString("\n") {
                listOf(
                    names[rnd.nextInt(names.size)],
                    teachers[rnd.nextInt(teachers.size)],
                    rooms[rnd.nextInt(rooms.size)],
                    dayCells[rnd.nextInt(dayCells.size)],
                    secCells[rnd.nextInt(secCells.size)],
                    secCells[rnd.nextInt(secCells.size)],
                    weekCells[rnd.nextInt(weekCells.size)]
                ).joinToString("|")
            }
        }
        return out
    }

    // ---------------- 语料：语义文本 ----------------

    private fun semanticCorpus(): List<String> {
        val out = ArrayList<String>()
        out += "高等数学（AII）\n周一 第1-2节 1-16周 教三201 童怀水"
        out += "高等数学\n(1-2节)1-16周/校区:抚州本部/场地:2-217/教师:童怀水\n周一"
        out += "我的课表\n====\n大学英语 周二 3-4节 4-15周 外语楼B203 李娜\n数据结构 周四 3-4节 1-16周 信息楼401"
        out += "高等数学\n周一\n第3-4节\n1-8周\n1-211\n王兴豪"
        out += "高等数学\n周一\n第3-4节\n1-8周\n1-211\n王兴豪\n\n大学物理\n周三\n第1-2节\n1-16周\n1-305"
        out += "==== 我的课表 ====\n线性代数 周天 第5-6节 1-8周 教二101 郑军"
        out += "线性代数 星期1 1-2节 1-8周"
        out += "线性代数 周八 第1-2节"
        out += "线性代数 周一"                       // 缺节次
        out += "周一 第1-2节"                          // 缺课名
        out += "高等数学 周一 第0-2节 1-16周"           // 节次越界
        out += "高等数学 周一 第3-2节 1-16周"           // 起止倒置
        out += "高等数学 周一 第1-2节 30-40周 教三201"   // 周次越界
        out += "高等数学 周一 第1-2节 1-16周(单) 教三201 张伟"
        out += "高等数学 周一 第1-2节 1~16周 场地:2-217 教师:童怀水"
        out += "高等数学 周一 第1节 1-16周"
        out += "----\n高等数学 周一 第1-2节 1-16周\n----\n大学英语 周二 第3-4节 1-8周"
        out += "大学英语(II) 周二 3-4节 4-15周 外语楼B203 李娜\n数据结构 周四 3-4节 1-16周 信息楼401"
        out += "某某课表\n高等数学 周一 1-2节 1-16周 教三201"
        out += "(1-2节)1-16周/场地:2-217/教师:童怀水\n周一\n高等数学"
        out += ""
        out += "没有任何语义标记的一段话"
        return out
    }

    private fun corpus(): List<String> {
        val out = ArrayList<String>()
        for (n in Fixtures.names()) {
            if (n.substringAfterLast('.', "").lowercase() in
                setOf("html", "htm", "txt", "csv", "tsv", "ics")
            ) out += Fixtures.text(n)
        }
        out += shareCorpus()
        out += semanticCorpus()
        return out
    }

    private fun compare(label: String, inputs: List<String>, make: (Int, Boolean) -> TextParser) {
        var n = 0
        val bad = ArrayList<String>()
        for (text in inputs) for (w in weeksMatrix) {
            n++
            val old = make(w, true)
            val new = make(w, false)
            val ca = old.canParse(text)
            val cb = new.canParse(text)
            if (ca != cb) {
                bad += "$label.canParse(w=$w)\n  输入:${esc(text)}\n  旧=$ca 新=$cb"
                continue
            }
            if (!ca) continue
            val pa = old.parse(text)
            val pb = new.parse(text)
            if (pa != pb) bad += "$label.parse(w=$w)\n  输入:${esc(text)}\n${dump(pa, pb)}"
        }
        if (bad.isNotEmpty()) {
            throw AssertionError("$label 出现 ${bad.size}/$n 处不一致：\n" + bad.take(4).joinToString("\n"))
        }
        println("[等价] $label：$n 组输入全部一致")
    }

    private fun dump(a: ParsedSchedule, b: ParsedSchedule) = buildString {
        append("  旧: drafts=${a.drafts.size}")
        a.drafts.forEach { append("\n    「${it.name}」${it.teacher}|${it.room}|d=${it.dayOfWeek}|" +
            "sec=${it.startSection}-${it.endSection}|w=${it.weeks}") }
        a.warnings.forEach { append("\n    warn(${it.index}) ${it.message}") }
        append("\n  新: drafts=${b.drafts.size}")
        b.drafts.forEach { append("\n    「${it.name}」${it.teacher}|${it.room}|d=${it.dayOfWeek}|" +
            "sec=${it.startSection}-${it.endSection}|w=${it.weeks}") }
        b.warnings.forEach { append("\n    warn(${it.index}) ${it.message}") }
    }

    private fun esc(s: String) = s.replace("\n", "\\n").replace("\r", "").take(180)

    @Test
    fun `ShareTextParser 与旧实现完全一致`() {
        val inputs = corpus()
        assertTrue("语料太少：${inputs.size}", inputs.size > 60)
        compare("ShareTextParser", inputs) { w, legacy ->
            if (legacy) LegacyShareTextParser(w) else ShareTextParser(w)
        }
    }

    @Test
    fun `SemanticListParser 与旧实现完全一致`() {
        compare("SemanticListParser", corpus()) { w, legacy ->
            if (legacy) LegacySemanticListParser(w) else SemanticListParser(w)
        }
    }
}
