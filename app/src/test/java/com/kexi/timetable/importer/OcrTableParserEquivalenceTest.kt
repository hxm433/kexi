package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.OcrBlock
import com.kexi.timetable.importer.parser.OcrTableParser
import com.kexi.timetable.importer.parser.cellsByColumn
import com.kexi.timetable.importer.parser.columnTexts
import com.kexi.timetable.importer.parser.dayCells
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import java.util.Random

/**
 * OCR 坐标解析器的双实现对照（行为等价重写 · P2-d）。
 *
 * 这个模块吃的是 OCR 的**包围盒坐标**，没有真实样本（PDF/图片跑不进 JVM），
 * 所以只能靠合成坐标：按教务表真实版式造表头 7 列、格子内 4~8 行、
 * 行高不一、上下留白、跨节次合并。另加固定种子的随机块流，覆盖
 * 「表头认不出 / 正文为空 / 单列不足 3 个」等退化路径。
 *
 * 三个对外函数都要比：`toGrid`（网格重建）、`dayCells`（按课名切格）、
 * `columnTexts`（整列文本）。
 */
class OcrTableParserEquivalenceTest {

    private fun b(text: String, l: Int, t: Int, r: Int, btm: Int) = OcrBlock(text, l, t, r, btm)

    /** 一张 7 天的标准表头，列宽 100，每列中心相差 100。 */
    private fun header(y: Int = 0, days: List<String> = listOf("星期一", "星期二", "星期三", "星期四", "星期五")) =
        listOf(b("节次", 0, y, 40, y + 20)) +
            days.mapIndexed { i, d -> b(d, 90 + i * 100, y, 150 + i * 100, y + 20) }

    private fun layouts(): List<Pair<String, List<OcrBlock>>> {
        val out = ArrayList<Pair<String, List<OcrBlock>>>()

        // 标准一格多行（现有测试的形态）
        out += "标准" to (header() + listOf(
            b("1-2", 0, 40, 40, 60),
            b("高等数学", 90, 40, 150, 60),
            b("张伟", 90, 62, 130, 80),
            b("1-16周", 90, 82, 150, 100),
            b("3-4", 0, 160, 40, 180),
            b("大学物理", 290, 160, 350, 180),
            b("王兴豪", 290, 182, 330, 200)
        ))

        // 一格 7 行（PDF 合并单元格典型）
        out += "七行一格" to (header() + listOf(
            b("1-2", 0, 40, 40, 60),
            b("高等数学(上)", 90, 40, 160, 56),
            b("(1-2节)1-16周", 90, 58, 170, 74),
            b("校区:抚州本部", 90, 76, 170, 92),
            b("场地:2-217", 90, 94, 160, 110),
            b("教师:童怀水", 90, 112, 160, 128),
            b("教学班:01", 90, 130, 140, 146),
            b("考核方式:考试", 90, 148, 160, 164)
        ))

        // 课名跨两行（「高级语言程序设计」+「（C）★」）
        out += "课名折行" to (header() + listOf(
            b("高级语言程序设计", 90, 40, 180, 56),
            b("（C）★", 90, 58, 130, 74),
            b("1-16周", 90, 76, 150, 92),
            b("教三201", 90, 94, 150, 110)
        ))

        // 大间距 = 换格
        out += "大间距换格" to (header() + listOf(
            b("高等数学", 90, 40, 150, 60),
            b("1-16周", 90, 62, 150, 80),
            b("大学英语", 90, 200, 150, 220),
            b("李娜", 90, 222, 130, 240)
        ))

        // 表头不在最上面（前面有标题块）
        out += "标题在前" to (listOf(
            b("我的课表", 0, 0, 200, 30),
            b("2026 秋季", 0, 32, 200, 60)
        ) + header(100) + listOf(
            b("1-2", 0, 140, 40, 160),
            b("高等数学", 90, 140, 150, 160)
        ))

        // 表头分散在多个 y（OCR 抖动）
        out += "表头抖动" to (listOf(
            b("星期一", 90, 0, 150, 20),
            b("星期二", 190, 3, 250, 23),
            b("星期三", 290, 6, 350, 26),
            b("星期四", 390, 9, 450, 29)
        ) + listOf(
            b("高等数学", 90, 60, 150, 80),
            b("大学英语", 290, 62, 350, 82)
        ))

        // 表头只有 2 个星期词 → 应返回空
        out += "表头不足" to listOf(
            b("星期一", 90, 0, 150, 20),
            b("星期二", 190, 0, 250, 20),
            b("高等数学", 90, 40, 150, 60),
            b("大学英语", 190, 40, 250, 60)
        )

        // 块太少（<4 / <6）
        out += "块不足4" to listOf(
            b("星期一", 90, 0, 150, 20),
            b("星期二", 190, 0, 250, 20),
            b("高等数学", 90, 40, 150, 60)
        )
        out += "块不足6" to listOf(
            b("星期一", 90, 0, 150, 20),
            b("星期二", 190, 0, 250, 20),
            b("星期三", 290, 0, 350, 20),
            b("高等数学", 90, 40, 150, 60),
            b("大学英语", 190, 40, 250, 60)
        )

        // 只有表头没有正文
        out += "只有表头" to header()

        // 空
        out += "空" to emptyList()

        // 正文行高差异极大
        out += "行高差异" to (header() + listOf(
            b("1-2", 0, 40, 40, 60),
            b("高等数学", 90, 40, 150, 60),
            b("张伟", 90, 62, 130, 80),
            b("3-4", 0, 200, 40, 240),
            b("大学物理", 290, 200, 350, 240)
        ))

        // 节次列在表头左侧之外（更左）
        out += "节次列在左侧" to (header() + listOf(
            b("第1节", -60, 40, -10, 60),
            b("高等数学", 90, 40, 150, 60),
            b("第3节", -60, 160, -10, 180),
            b("大学英语", 190, 160, 250, 180)
        ))

        // 生成式：随机块流（固定种子）
        val rnd = Random(2026)
        val texts = listOf(
            "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日",
            "高等数学", "大学英语", "1-16周", "张伟", "教三201", "（C）★", "教学班组成",
            "体育(篮球)", "1-211", "光学★", "备注：", "/场地:2-217"
        )
        repeat(30) {
            val n = 6 + rnd.nextInt(30)
            val blocks = (0 until n).map {
                val x = rnd.nextInt(600)
                val y = rnd.nextInt(400)
                b(texts[rnd.nextInt(texts.size)], x, y, x + 40 + rnd.nextInt(80), y + 14 + rnd.nextInt(20))
            }
            out += "随机$it" to blocks
        }
        return out
    }

    @Test
    fun `toGrid 与旧实现完全一致`() {
        val bad = ArrayList<String>()
        for ((name, blocks) in layouts()) {
            val a = LegacyOcrTableParser().toGrid(blocks)
            val c = OcrTableParser().toGrid(blocks)
            if (a != c) bad += "$name\n  旧(${a.size})=${a}\n  新(${c.size})=${c}"
        }
        if (bad.isNotEmpty()) {
            throw AssertionError("toGrid 出现 ${bad.size} 处不一致：\n" + bad.take(2).joinToString("\n"))
        }
        println("[等价] toGrid：${layouts().size} 组一致")
    }

    @Test
    fun `dayCells 与旧实现完全一致`() {
        val bad = ArrayList<String>()
        for ((name, blocks) in layouts()) {
            val a = legacyDayCells(blocks)
            val c = dayCells(blocks)
            if (a.size != c.size || a.zip(c).any { (x, y) ->
                    x.day != y.day || x.text != y.text || x.top != y.top || x.bottom != y.bottom
                }
            ) {
                bad += "$name\n  旧(${a.size})=$a\n  新(${c.size})=$c"
            }
        }
        if (bad.isNotEmpty()) {
            throw AssertionError("dayCells 出现 ${bad.size} 处不一致：\n" + bad.take(2).joinToString("\n"))
        }
        println("[等价] dayCells：${layouts().size} 组一致")
    }

    @Test
    fun `columnTexts 与 cellsByColumn 与旧实现完全一致`() {
        val bad = ArrayList<String>()
        for ((name, blocks) in layouts()) {
            val a = legacyColumnTexts(blocks)
            val c = columnTexts(blocks)
            if (a != c) bad += "$name columnTexts\n  旧=$a\n  新=$c"

            val d = legacyCellsByColumn(blocks)
            val e = cellsByColumn(blocks)
            if (d != e) bad += "$name cellsByColumn\n  旧=$d\n  新=$e"
        }
        if (bad.isNotEmpty()) {
            throw AssertionError("列级输出出现 ${bad.size} 处不一致：\n" + bad.take(2).joinToString("\n"))
        }
        println("[等价] columnTexts / cellsByColumn：${layouts().size} 组一致")
    }

    @Test
    fun `现有 OCR 用例的断言在新实现上依然成立`() {
        // 逐字复刻 OcrTableParserTest 的坐标与断言（表头从 x=110 起、步长 100），
        // 防止重写把"一格三行"拆开。原用例没有断言 dayCells 格数，这里也不加。
        val blocks = listOf(
            b("节次", 0, 0, 40, 20),
            b("星期一", 110, 0, 170, 20),
            b("星期二", 210, 0, 270, 20),
            b("星期三", 310, 0, 370, 20),
            b("1-2", 0, 40, 40, 60),
            b("高等数学", 110, 40, 170, 60),
            b("张伟", 110, 62, 150, 80),
            b("1-16周", 110, 82, 170, 100),
            b("3-4", 0, 160, 40, 180),
            b("大学物理", 210, 160, 270, 180)
        )
        val grid = OcrTableParser().toGrid(blocks)
        assertTrue("应当至少有表头 + 两行", grid.size >= 3)

        val cell = grid[1][1]
        assertTrue("课名要在格子里：$cell", cell.contains("高等数学"))
        assertTrue("教师要在同一格：$cell", cell.contains("张伟"))
        assertTrue("周次要在同一格：$cell", cell.contains("1-16周"))

        assertEquals("3-4", grid[2][0].trim())
        assertTrue(grid[2][2].contains("大学物理"))
    }
}
