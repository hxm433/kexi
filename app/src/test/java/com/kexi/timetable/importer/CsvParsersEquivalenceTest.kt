package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.ChineseCsvParser
import com.kexi.timetable.importer.parser.CsvParser
import com.kexi.timetable.importer.parser.TextParser
import com.kexi.timetable.importer.parser.WakeUpCsvParser
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * 三个 CSV 解析器的双实现对照（行为等价重写 · P2-b）。
 *
 * 做法与 P2-a 一致：改动前的实现逐字复制到 [LegacyCsvParser] /
 * [LegacyChineseCsvParser] / [LegacyWakeUpCsvParser]，让新旧实现跑同一批 CSV，
 * 同时比 `canParse` 与 `parse` 的完整结果（草稿逐字段 + 警告逐条 + 来源）。
 *
 * 语料：
 *  1. 全部真实样本（24 份，含非 CSV 的——它们会走 `canParse=false` 分支，同样要一致）；
 *  2. 生成式 CSV：4 种表头 × 3 种分隔符 × 5 组行 × 3 个 totalWeeks；
 *  3. 边界：空表、只有表头、缺列、BOM、CRLF、引号内含逗号、坏日期/坏节次/坏周次。
 *
 * 特别说明：`totalWeeks` 会改变"周次无法解析时回落到全部周"的结果，
 * 所以每个输入都在 16 / 20 / 25 三个值下各比一次。
 */
class CsvParsersEquivalenceTest {

    // ---------------- 语料 ----------------

    private val names = listOf("高等数学", "大学英语", "数据结构", "体育(篮球)", "创新创业基础")
    private val days = listOf("1", "2", "7", "周一", "星期一", "周天", "", "8", "周三", "0")
    private val starts = listOf("1", "3", "12", "", "x", "0", "25")
    private val ends = listOf("2", "4", "", "12", "x")
    private val weeksCol = listOf("1-16", "1-8", "1-8,10-16", "1-16周", "单周", "", "x", "1,3,5", "1~16")
    private val teachers = listOf("张伟", "", "李娜", "童怀水")
    private val rooms = listOf("教三201", "", "A301", "线上")

    private fun row(rnd: Random): List<String> = listOf(
        names[rnd.nextInt(names.size)],
        teachers[rnd.nextInt(teachers.size)],
        rooms[rnd.nextInt(rooms.size)],
        days[rnd.nextInt(days.size)],
        starts[rnd.nextInt(starts.size)],
        ends[rnd.nextInt(ends.size)],
        weeksCol[rnd.nextInt(weeksCol.size)]
    )

    private fun join(header: List<String>, rows: List<List<String>>, delim: Char): String =
        (listOf(header) + rows).joinToString("\n") { it.joinToString(delim.toString()) }

    /** 生成式 CSV：覆盖三种解析器各自认的表头形态。 */
    private fun generated(): List<String> {
        val rnd = Random(2026)
        val out = ArrayList<String>()

        val headers = listOf(
            // 通用英文表头（CsvParser）
            listOf("name", "teacher", "room", "day", "start", "end", "weeks"),
            listOf("Name", "Teacher", "Room", "Day", "Start", "End", "Weeks"),
            listOf("name", "room", "day", "start", "weeks"),          // 缺 end / teacher
            // 中文合并节次（ChineseCsvParser）
            listOf("课程名称", "星期", "节次", "教师", "地点", "周次"),
            listOf("课程", "周几", "节数", "老师", "上课地点", "周数"),
            // 中文开始/结束两列（Chinese + WakeUp 都认）
            listOf("课程名称", "星期", "开始节数", "结束节数", "老师", "地点", "周数")
        )

        for (header in headers) {
            for (delim in listOf(',', '\t', ';')) {
                repeat(4) {
                    val rows = List(1 + rnd.nextInt(5)) { row(rnd) }
                    out += join(header, rows, delim)
                }
            }
        }

        // WakeUp 专用分隔符嗅探路径（表头里带「课程名称;星期」「课程名称\t星期」）
        val wakeHeader = listOf("课程名称", "星期", "开始节数", "结束节数", "老师", "地点", "周数")
        out += join(wakeHeader, List(4) { row(rnd) }, ';')
        out += join(wakeHeader, List(4) { row(rnd) }, '\t')

        // 边界：空 / 只有表头 / 只有一行 / 缺必要列 / 多余空列 / 引号 / BOM / CRLF
        out += ""
        out += "   \n  \n"
        out += "name,day,start,end,weeks"
        out += "高等数学,1,1,2,1-16"
        out += "a,b,c\n1,2,3"
        out += "\"高等数学,讨论\",张伟,教三201,1,1,2,1-16\n\"大学英语\",,,\n,2,3,4,1-8"
        out += "\uFEFFname,teacher,room,day,start,end,weeks\n高等数学,张伟,教三201,1,1,2,1-16"
        out += "name,teacher,room,day,start,end,weeks\r\n高等数学,张伟,教三201,1,1,2,1-16\r\n"
        out += "课程名称;星期;节次\n高等数学;1;1-2"
        out += "课程名称;星期;开始节数;结束节数\n高等数学;周一;1;2"
        out += "课程名称,星期,节次\n高等数学,,1-2\n大学英语,3,"
        out += "课程名称\t星期\t开始节数\t结束节数\t周数\n高等数学\t1\t1\t2\t1-16"

        // 定向补：同时存在「节次」与「开始/结束节数」两组列（走回落分支）
        out += "课程名称,星期,节次,开始节数,结束节数\n高等数学,1,x,3,4"
        out += "课程名称,星期,节次,开始节数,结束节数\n高等数学,1,1-2,5,6"
        out += "课程名称,星期,节次,开始节数,结束节数\n高等数学,1,,4"
        out += "课程名称,星期,节次,开始节数,结束节数\n高等数学,1,99,7,8"
        // 节次越界 / 单值 / 中文标记
        out += "课程名称,星期,节次\n高等数学,1,第21节"
        out += "课程名称,星期,节次\n高等数学,1,第3节"
        out += "课程名称,星期,节次\n高等数学,1,7"
        // 重复列名（WakeUp 的 associate 取最后一个）
        out += "课程名称,课程名称,星期,开始节数\n甲,乙,1,2"
        out += "name,name,day,start,end,weeks\n甲,乙,1,1,2,1-16"
        // 表头带空格
        out += "课程名称 , 星期 , 开始节数 , 结束节数 \n高等数学 , 1 , 1 , 2 "

        // 全角分号分隔（中文输入法下最常见的形态）。
        // 这条是回归用例：原实现检测到全角 `；` 却固定返回半角 `;`，
        // 于是整行被当成一列、解析为空。加入语料后新旧实现都必须把它解析出来。
        out += "课程名称；星期；节次；教师；地点；周次\n高等数学；周一；1-2；张伟；教三201；1-16"
        out += "课程名称；星期；开始节数；结束节数；老师；地点；周数\n大学英语；3；1；2；李娜；A301；1-8"
        out += "课程；周几；节数；老师；上课地点；周数\n数据结构；5；3-4；童怀水；线上；1~16"

        return out
    }

    private fun corpus(): List<String> {
        val out = ArrayList<String>()
        for (name in Fixtures.names()) {
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext in setOf("html", "htm", "txt", "csv", "tsv", "ics", "docx")) {
                // 二进制不参与（docx），其余按文本
                if (ext != "docx") out += Fixtures.text(name)
            }
        }
        out += generated()
        return out
    }

    private val weeksMatrix = listOf(16, 20, 25)

    // ---------------- 对照 ----------------

    private fun compare(label: String, old: TextParser, new: TextParser, inputs: List<String>): Int {
        var n = 0
        val bad = ArrayList<String>()
        for (text in inputs) {
            for (w in weeksMatrix) {
                // totalWeeks 不同的新实例
                val a = rebuild(label, old, w)
                val b = rebuild(label, new, w)
                n++
                val ca = a.canParse(text)
                val cb = b.canParse(text)
                if (ca != cb) {
                    bad += "$label.canParse(totalWeeks=$w)\n  输入: ${esc(text)}\n  旧=$ca 新=$cb"
                    continue
                }
                if (!ca) continue
                val pa = a.parse(text)
                val pb = b.parse(text)
                if (pa != pb) {
                    bad += "$label.parse(totalWeeks=$w)\n  输入: ${esc(text)}\n  旧=${dump(pa)}\n  新=${dump(pb)}"
                }
            }
        }
        if (bad.isNotEmpty()) {
            throw AssertionError(
                "$label 出现 ${bad.size} 处与旧实现不一致（共 $n 组）。\n" +
                    "按 06-P2a-提案 §1.3 的等价判定，不通过不得合入。\n\n前 5 处：\n" +
                    bad.take(5).joinToString("\n")
            )
        }
        println("[等价] $label：$n 组输入全部一致")
        return n
    }

    /** totalWeeks 是构造参数，只能按需重建；三个解析器都只有这一个参数。 */
    private fun rebuild(label: String, p: TextParser, w: Int): TextParser = when (label) {
        "CsvParser" -> if (p is LegacyCsvParser) LegacyCsvParser(w) else CsvParser(w)
        "ChineseCsvParser" ->
            if (p is LegacyChineseCsvParser) LegacyChineseCsvParser(w) else ChineseCsvParser(w)
        else -> if (p is LegacyWakeUpCsvParser) LegacyWakeUpCsvParser(w) else WakeUpCsvParser(w)
    }

    private fun dump(s: ParsedSchedule): String = buildString {
        append("drafts=${s.drafts.size}")
        s.drafts.forEach { d ->
            append("\n      「${d.name}」t=${d.teacher} r=${d.room} day=${d.dayOfWeek} " +
                "sec=${d.startSection}-${d.endSection} weeks=${d.weeks} " +
                "conf=${d.confidence} issues=${d.issues}")
        }
        s.warnings.forEach { append("\n      warn(${it.index}) ${it.message}") }
        append("\n      source=${s.source}")
    }

    private fun esc(s: String) = s.replace("\n", "\\n").replace("\r", "\\r").take(200)

    @Test
    fun `CsvParser 与旧实现完全一致`() {
        val inputs = corpus()
        assertTrue("语料太少：${inputs.size}", inputs.size > 40)
        compare("CsvParser", LegacyCsvParser(), CsvParser(), inputs)
    }

    @Test
    fun `ChineseCsvParser 与旧实现完全一致`() {
        compare("ChineseCsvParser", LegacyChineseCsvParser(), ChineseCsvParser(), corpus())
    }

    @Test
    fun `WakeUpCsvParser 与旧实现完全一致`() {
        compare("WakeUpCsvParser", LegacyWakeUpCsvParser(), WakeUpCsvParser(), corpus())
    }

    @Test
    fun `真实样本上三个解析器的命中情况一致`() {
        // 单独再锁一次"哪份样本被哪个解析器吃下"——这决定导入结果，是用户可见行为
        val fixtures = Fixtures.names().filter {
            it.substringAfterLast('.', "").lowercase() in setOf("csv", "tsv", "txt", "html", "htm", "ics")
        }
        val bad = ArrayList<String>()
        for (name in fixtures) {
            val text = Fixtures.text(name)
            val pairs = listOf(
                Triple("Csv", LegacyCsvParser(20) to CsvParser(20), ""),
                Triple("Cn", LegacyChineseCsvParser(20) to ChineseCsvParser(20), ""),
                Triple("Wake", LegacyWakeUpCsvParser(20) to WakeUpCsvParser(20), "")
            )
            for ((tag, pair) in pairs) {
                val (old, new) = pair
                if (old.canParse(text) != new.canParse(text)) {
                    bad += "$name / $tag: canParse 旧=${old.canParse(text)} 新=${new.canParse(text)}"
                }
            }
        }
        if (bad.isNotEmpty()) throw AssertionError("命中情况不一致：\n" + bad.joinToString("\n"))
        println("[等价] 样本命中情况：${fixtures.size} 份全部一致")
    }
}
