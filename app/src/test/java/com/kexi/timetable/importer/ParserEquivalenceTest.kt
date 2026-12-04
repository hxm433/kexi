package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.GridExtract
import com.kexi.timetable.importer.parser.isMetaFragment
import com.kexi.timetable.importer.parser.parseCellText
import com.kexi.timetable.importer.parser.sectionOf
import com.kexi.timetable.importer.parser.splitCsvLine
import com.kexi.timetable.importer.parser.splitCsvRows
import com.kexi.timetable.importer.parser.weeksOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 解析层公共底座的**双实现对照**（行为等价重写 · P2-a）。
 *
 * 做法：把改动前的实现逐字复制到 [LegacyCellText] / [LegacyGridExtract]（测试源集，
 * 不进产品包），再让新旧实现跑**完全相同的语料**，逐字段比对输出。
 *
 * 语料不是随手编的，而是：
 *  1. 20 份真实样本里出现的**每一行**（含脏数据、备注行、时间行）；
 *  2. 每份样本的**整段文本**（多行状态机才走得到「换老师换教室」的分支）；
 *  3. 手工边界集（B-01…B-10）；
 *  4. HTML / DOCX 样本整表还原结果。
 *
 * 任一条不一致 = 重写引入行为差异，直接失败并打印输入与两侧输出。
 */
class ParserEquivalenceTest {

    private val totalWeeks = 20

    // ---------------- 语料 ----------------

    /** 只取文本类样本，PDF / 图片不参与（JVM 跑不了）。 */
    private fun textFixtures(): List<String> = Fixtures.names().filter {
        it.substringAfterLast('.', "").lowercase() in
            setOf("html", "htm", "txt", "csv", "tsv", "ics")
    }

    private fun allLines(): List<String> {
        val out = ArrayList<String>()
        for (name in textFixtures()) {
            Fixtures.text(name).split('\n', '\r').forEach { out += it }
        }
        return out
    }

    /** 手工边界集：与 `06-P2a-提案.md` §2.2 的 B-01…B-10 对应。 */
    private val boundaries = listOf(
        "高等数学\n张伟\n教三201\n1-16周",
        "高等数学(1-2节)1-8周 教三201",
        "大学英语 1-16周(单)",
        "体育(篮球)\n1-211",
        "08:00-09:35",
        "1-2",
        "3-4节",
        "备注：",
        "——",
        "",
        "　",
        "（1-2节）\n1-16周\n/场地:2-217/教师:童怀水",
        "1-16周(单) 军事理论 郑军 文科楼201",
        "9-16周 化学实验 冯雪 化学楼B01",
        "1-16周 创新创业基础 线上 腾讯会议",
        "高级语言程序设计\n（C）★",
        "大学生职业发展与就业\n指导（II）★",
        "成\n光学",
        "学班:电路分析-0004/教学班电磁学",
        "第3节",
        "第 3 节",
        "1~16周",
        "1—16周",
        "1,3,5周",
        "1-8,10-16周",
        "第1-2节 高数 张三",
        "场地:2-217",
        "教师:童怀水",
        "校区:东区",
        "学分:3.0",
        "201",
        "A301",
        "B-217",
        "王兴豪",
        "郑军",
        "热学",
        "大学物理",
        "体育",
        "Algorithms",
        "John Smith",
        "1-16",
        "16-1周",
        "0-5周",
        "第40节",
        "第3-2节"
    )

    private fun corpus(): List<String> = allLines() + boundaries + generatedCorpus()

    /**
     * 生成式语料：真实样本只有 257 行，覆盖不到「换老师换教室」「一行平铺多字段」
     * 这类只在特定组合下才走到的分支。这里用固定种子做确定性组合，
     * 保证同一份代码每次跑的都是同一批输入（可复现，不是随机测试）。
     */
    private val tokenPool = listOf(
        "高等数学", "大学英语", "数据结构", "体育(篮球)", "军事理论", "创新创业基础",
        "高级语言程序设计", "大学生职业发展与就业指导", "热学", "光学", "电磁学",
        "张伟", "李娜", "王兴豪", "童怀水", "郑军", "冯雪", "John Smith", "外教A",
        "教三201", "教三305", "外语楼B203", "信息楼401", "文科楼201", "化学楼B01",
        "2-217", "A301", "B-217", "1-211", "线上", "腾讯会议",
        "1-16周", "1-8周", "9-16周", "1-16周(单)", "1-16周（双）", "1,3,5周", "1-8,10-16周",
        "1~16周", "1—16周", "3周", "16周",
        "1-2节", "第3节", "第 3 节", "3-4节", "(1-2节)", "（5-6节）", "1-2",
        "08:00-09:35", "10:00", "第1-2节",
        "场地:2-217", "教师:童怀水", "教室:教三201", "校区:东区", "学分:3.0",
        "教学班组成", "考核方式", "选课备注", "总学时", "周学时",
        "备注：", "——", "★", "（C）★", "（II）★", "学班:电路分析-0004", "/", "|",
        "201", "0", "16-1", "第40节", "第3-2节", "null", "-", "，", ""
    )

    private fun generatedCorpus(): List<String> {
        val rnd = java.util.Random(42)
        val out = ArrayList<String>(tokenPool.size + 4000)
        tokenPool.forEach { out += it }
        repeat(4000) {
            val n = 2 + rnd.nextInt(3)          // 2..4 行
            out += (0 until n).joinToString("\n") { tokenPool[rnd.nextInt(tokenPool.size)] }
        }
        return out
    }

    // ---------------- 对照 ----------------

    private fun diffCellText(input: String): String? {
        val a = legacyParseCellText(input, totalWeeks)
        val b = parseCellText(input, totalWeeks)
        if (a == b) return null
        return "parseCellText\n  输入: ${esc(input)}\n  旧: $a\n  新: $b"
    }

    private fun diffScalars(input: String): String? {
        val sa = legacySectionOf(input)
        val sb = sectionOf(input)
        if (sa != sb) return "sectionOf\n  输入: ${esc(input)}\n  旧: $sa\n  新: $sb"
        val wa = legacyWeeksOf(input, totalWeeks)
        val wb = weeksOf(input, totalWeeks)
        if (wa != wb) return "weeksOf\n  输入: ${esc(input)}\n  旧: $wa\n  新: $wb"
        val ma = legacyIsMetaFragment(input)
        val mb = isMetaFragment(input)
        if (ma != mb) return "isMetaFragment\n  输入: ${esc(input)}\n  旧: $ma\n  新: $mb"
        return null
    }

    private fun esc(s: String) = s.replace("\n", "\\n").replace("\r", "\\r").take(160)

    @Test
    fun `逐行语料上 parseCellText 与旧实现完全一致`() {
        val inputs = corpus()
        assertTrue("语料太少（${inputs.size}），对照没有意义", inputs.size > 200)
        val bad = ArrayList<String>()
        for (i in inputs) diffCellText(i)?.let { bad += it }
        report(bad, "parseCellText", inputs.size)
    }

    @Test
    fun `逐行语料上 sectionOf weeksOf isMetaFragment 与旧实现完全一致`() {
        val inputs = corpus()
        val bad = ArrayList<String>()
        for (i in inputs) diffScalars(i)?.let { bad += it }
        report(bad, "标量函数", inputs.size)
    }

    @Test
    fun `整份样本文本上 parseCellText 与旧实现完全一致`() {
        val bad = ArrayList<String>()
        for (name in textFixtures()) {
            val text = Fixtures.text(name)
            val a = legacyParseCellText(text, totalWeeks)
            val b = parseCellText(text, totalWeeks)
            if (a != b) bad += "$name\n  旧: $a\n  新: $b"
        }
        report(bad, "整段文本", textFixtures().size)
    }

    @Test
    fun `CSV 切分与旧实现完全一致`() {
        val bad = ArrayList<String>()
        var n = 0
        for (name in textFixtures()) {
            val text = Fixtures.text(name)
            for (delim in listOf(',', ';', '\t', '|')) {
                for (line in text.split('\n', '\r')) {
                    n++
                    val a = legacySplitCsvLine(line, delim)
                    val b = splitCsvLine(line, delim)
                    if (a != b) bad += "splitCsvLine(delim=${esc(delim.toString())})\n  输入: ${esc(line)}\n  旧: $a\n  新: $b"
                }
                n++
                val ra = legacySplitCsvRows(text, delim)
                val rb = splitCsvRows(text, delim)
                if (ra != rb) bad += "splitCsvRows($name, delim=${esc(delim.toString())})\n  旧行数 ${ra.size}\n  新行数 ${rb.size}"
            }
        }
        // 手工边界
        for (s in listOf(
            "\"课堂,讨论\",2,3",
            "\"a\"\"b\",c",
            "\"\"",
            "a,,b",
            " , , ",
            "\"含\n换行\",x",
            "\"未闭合,x,y",
            "尾随逗号,",
            ",前置逗号"
        )) {
            n++
            for (delim in listOf(',', ';')) {
                val a = legacySplitCsvLine(s, delim)
                val b = splitCsvLine(s, delim)
                if (a != b) bad += "splitCsvLine\n  输入: ${esc(s)}\n  旧: $a\n  新: $b"
            }
            val ra = legacySplitCsvRows(s, ',')
            val rb = splitCsvRows(s, ',')
            if (ra != rb) bad += "splitCsvRows\n  输入: ${esc(s)}\n  旧: $ra\n  新: $rb"
        }
        report(bad, "CSV 切分", n)
    }

    @Test
    fun `HTML 与 DOCX 表格还原与旧实现完全一致`() {
        val bad = ArrayList<String>()
        var n = 0
        for (name in Fixtures.names()) {
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext == "html" || ext == "htm") {
                n++
                val html = Fixtures.text(name)
                val a = LegacyGridExtract.fromHtml(html)
                val b = GridExtract.fromHtml(html)
                if (a != b) bad += "fromHtml($name)\n  旧 ${a.size} 行: $a\n  新 ${b.size} 行: $b"
            } else if (ext == "docx") {
                n++
                val bytes = Fixtures.bytes(name)
                val a = LegacyGridExtract.fromDocx(bytes)
                val b = GridExtract.fromDocx(bytes)
                if (a != b) bad += "fromDocx($name)\n  旧 ${a.size} 行: $a\n  新 ${b.size} 行: $b"
            }
        }
        assertTrue("没有表格样本", n >= 5)
        report(bad, "表格还原", n)
    }

    private fun report(bad: List<String>, what: String, n: Int) {
        if (bad.isEmpty()) {
            println("[等价] $what：$n 组输入全部一致")
            return
        }
        val head = bad.take(8).joinToString("\n")
        throw AssertionError(
            "$what 出现 ${bad.size} 处与旧实现不一致（共 $n 组输入）。\n" +
                "按 06-P2a-提案 §1.3，等价判定不通过，不得合入。\n\n前 8 处：\n$head"
        )
    }

    @Test
    fun `对照实现确实不在产品源集`() {
        val mainSrc = java.io.File("src/main/java/com/kexi/timetable/importer/parser")
        val hits = mainSrc.listFiles().orEmpty()
            .filter { it.name.endsWith(".kt") }
            .filter { it.readText().contains("legacyParseCellText") || it.readText().contains("LegacyGridExtract") }
        assertEquals("对照实现被误留进产品代码：${hits.map { it.name }}", 0, hits.size)
    }
}
