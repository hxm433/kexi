package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.parser.GridExtract
import com.kexi.timetable.importer.parser.TableGridParser
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * `TableGridParser` 的双实现对照（行为等价重写 · P2-c）。
 *
 * 这是 HTML / DOCX / OCR 三条输入的**共同出口**，所以除了直接喂合成网格，
 * 还必须喂「真实样本经 GridExtract 还原出来的网格」——那是唯一能覆盖
 * rowspan 铺平、表头在中间行、节次列靠猜这些真实形态的入口。
 */
class TableGridParserEquivalenceTest {

    private val scheme = SectionScheme(
        name = "默认", uniform = true, firstStartMinute = 8 * 60,
        sectionMinutes = 45, breakMinutes = 10, slotCount = 12
    )

    private val weeksMatrix = listOf(16, 20)
    private val maxMatrix = listOf(12, 15)

    // ---------------- 真实网格 ----------------

    private fun realGrids(): List<Pair<String, List<List<String>>>> {
        val out = ArrayList<Pair<String, List<List<String>>>>()
        for (n in Fixtures.names()) {
            when (n.substringAfterLast('.', "").lowercase()) {
                "html", "htm" -> out += n to GridExtract.fromHtml(Fixtures.text(n))
                "docx" -> out += n to GridExtract.fromDocx(Fixtures.bytes(n))
            }
        }
        return out
    }

    // ---------------- 合成网格 ----------------

    private fun synthetic(): List<List<List<String>>> {
        val out = ArrayList<List<List<String>>>()

        // 空 / 单列 / 单行
        out.add(emptyList())
        out += listOf(listOf("只有一列"))
        out += listOf(listOf("节次", "星期一", "星期二"))
        // 正常课表：表头 + 3 行
        out += listOf(
            listOf("节次", "星期一", "星期二", "星期三"),
            listOf("第1节", "高等数学\n张伟\n教三201", "", ""),
            listOf("第2节", "", "大学英语\n李娜\n外语楼", ""),
            listOf("第3节", "", "", "数据结构\n陈立\n信息楼401")
        )
        // 表头带星期几全称 / 单字
        out += listOf(
            listOf("", "星期一", "星期二"),
            listOf("1", "高数", ""),
            listOf("2", "", "英语")
        )
        out += listOf(
            listOf("", "一", "二", "三"),
            listOf("1-2", "高数", "", ""),
            listOf("3-4", "", "英语", "")
        )
        // 表头在中间（前面有标题行）
        out += listOf(
            listOf("我的课表", "", ""),
            listOf("", "", ""),
            listOf("节次", "周一", "周二"),
            listOf("第1-2节", "高数", ""),
            listOf("第3-4节", "", "英语")
        )
        // 只有 1 个星期列 → 应报「没找到星期表头」
        out += listOf(
            listOf("节次", "星期一"),
            listOf("第1节", "高数")
        )
        // 节次列用时间
        out += listOf(
            listOf("时间", "星期一", "星期二"),
            listOf("08:00-08:45", "高数", ""),
            listOf("08:55-09:40", "", "英语"),
            listOf("10:00-10:45", "物理", "")
        )
        // 节次列是裸数字 / 裸区间 / 中文大节
        out += listOf(
            listOf("", "星期一", "星期二"),
            listOf("1", "高数", ""),
            listOf("2", "", "英语")
        )
        out += listOf(
            listOf("", "星期一", "星期二"),
            listOf("1-2", "高数", ""),
            listOf("3-4", "", "英语")
        )
        out += listOf(
            listOf("", "星期一", "星期二"),
            listOf("第一大节", "高数", ""),
            listOf("第二大节", "", "英语")
        )
        // 没有节次列（纯靠行号推断 → 应 YELLOW）
        out += listOf(
            listOf("", "星期一", "星期二"),
            listOf("", "高数", ""),
            listOf("", "", "英语")
        )
        // rowspan 铺平后的重复（相邻同名同教室）
        out += listOf(
            listOf("节次", "星期一", "星期二"),
            listOf("第1节", "高数\n张伟\n教三201", ""),
            listOf("第2节", "高数\n张伟\n教三201", ""),
            listOf("第3节", "高数\n张伟\n教三201", "英语\n李娜\n外语楼")
        )
        // 一格多课 / 换老师换教室
        out += listOf(
            listOf("节次", "星期一"),
            listOf("第1-2节", "高等数学(上)\n张伟\n1-6周\n教三201\n7-16周\n李娜\n教三305"),
            listOf("第3-4节", "")
        )
        // 元数据残片进格
        out += listOf(
            listOf("节次", "星期一"),
            listOf("1", "/场地:2-217\n教学班组成\n高数"),
            listOf("2", "第40节 物理")
        )
        // 节次越界
        out += listOf(
            listOf("节次", "星期一"),
            listOf("第1-20节", "高数"),
            listOf("第0节", "英语"),
            listOf("25", "物理")
        )
        // 全空数据行（表头续行）
        out += listOf(
            listOf("节次", "星期一", "星期二"),
            listOf("第1节", "", ""),
            listOf("第2节", "", "")
        )
        // 宽度不齐（行长度不同）
        out += listOf(
            listOf("节次", "星期一", "星期二", "星期三"),
            listOf("第1节", "高数"),
            listOf("第2节", "", "英语", "", "多出来的一列")
        )

        // 生成式：随机网格
        val rnd = Random(99)
        val dayWords = listOf("星期一", "星期二", "周三", "四", "礼拜五", "星期六", "星期日", "", "节次")
        val secCells = listOf("1", "2", "3", "1-2", "3-4", "第1节", "08:00-08:45", "", "第0节", "25", "第1-20节")
        val courseCells = listOf(
            "", "高数", "高数\n张伟\n教三201", "英语\n李娜", "高等数学(上)\n张伟\n1-6周\n教三201\n7-16周\n李娜\n教三305",
            "体育(篮球)\n1-211", "教学班组成", "/场地:2-217", "备注：", "★"
        )
        repeat(60) {
            val cols = 2 + rnd.nextInt(4)               // 2..5 列
            val rows = 1 + rnd.nextInt(6)               // 1..6 行
            val header = List(cols) { if (it == 0) secCells[rnd.nextInt(secCells.size)] else dayWords[rnd.nextInt(dayWords.size)] }
            out.add(listOf(header) + (0 until rows).map {
                List(cols) { c ->
                    if (c == 0) secCells[rnd.nextInt(secCells.size)]
                    else courseCells[rnd.nextInt(courseCells.size)]
                }
            })
        }
        return out
    }

    // ---------------- 对照 ----------------

    private fun compare(name: String, grids: List<List<List<String>>>, withScheme: Boolean) {
        var n = 0
        val bad = ArrayList<String>()
        for (grid in grids) for (w in weeksMatrix) for (maxSec in maxMatrix) {
            n++
            val s = if (withScheme) scheme else null
            val old = LegacyTableGridParser(w, maxSec, s).parse(grid)
            val new = TableGridParser(w, maxSec, s).parse(grid)
            if (old != new) bad += "$name(w=$w,max=$maxSec)\n  网格=${grid}\n${dump(old, new)}"
        }
        if (bad.isNotEmpty()) {
            throw AssertionError("$name 出现 ${bad.size}/$n 处不一致：\n" + bad.take(2).joinToString("\n"))
        }
        println("[等价] $name：$n 组输入全部一致")
    }

    private fun dump(a: ParsedSchedule, b: ParsedSchedule) = buildString {
        append("  旧(${a.drafts.size}):")
        a.drafts.forEach { append("\n    「${it.name}」${it.teacher}|${it.room}|d=${it.dayOfWeek}|" +
            "sec=${it.startSection}-${it.endSection}|w=${it.weeks}|${it.confidence}|${it.issues}") }
        a.warnings.forEach { append("\n    warn(${it.index}) ${it.message}") }
        append("\n  新(${b.drafts.size}):")
        b.drafts.forEach { append("\n    「${it.name}」${it.teacher}|${it.room}|d=${it.dayOfWeek}|" +
            "sec=${it.startSection}-${it.endSection}|w=${it.weeks}|${it.confidence}|${it.issues}") }
        b.warnings.forEach { append("\n    warn(${it.index}) ${it.message}") }
    }

    @Test
    fun `合成网格上与旧实现完全一致（无节次表）`() {
        compare("合成网格/无节次表", synthetic(), withScheme = false)
    }

    @Test
    fun `合成网格上与旧实现完全一致（有节次表）`() {
        compare("合成网格/有节次表", synthetic(), withScheme = true)
    }

    @Test
    fun `真实 HTML 与 DOCX 还原网格上与旧实现完全一致`() {
        val grids = realGrids().map { it.second }
        assertTrue("没有拿到真实网格", grids.isNotEmpty())
        compare("真实网格/有节次表", grids, withScheme = true)
    }

    @Test
    fun `dayOf 解析与旧实现完全一致`() {
        val samples = listOf(
            "星期一", "星期二", "周三", "礼拜五", "星期六", "星期日", "周天", "一", "七", "八",
            "星期一 第1-2节", " 星期一 ", "", "  ", "节次", "时间", "Monday", "1", "星期", "周"
        )
        val bad = samples.filter {
            LegacyTableGridParser(20, 12, scheme).dayOf(it) != TableGridParser(20, 12, scheme).dayOf(it)
        }
        if (bad.isNotEmpty()) throw AssertionError("dayOf 不一致：$bad")
        println("[等价] dayOf：${samples.size} 组一致")
    }
}
