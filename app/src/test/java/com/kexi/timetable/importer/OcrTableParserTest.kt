package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.OcrBlock
import com.kexi.timetable.importer.parser.OcrTableParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OCR 坐标 → 网格。
 *
 * 用构造的坐标块模拟一张截图：一个格子里有课名/教师/周次三行文字。
 * 关键断言是**这三行要合并成一个单元格**，而不是变成三条课。
 */
class OcrTableParserTest {

    private fun b(text: String, l: Int, t: Int, r: Int, btm: Int) = OcrBlock(text, l, t, r, btm)

    private val header = listOf(
        b("节次", 0, 0, 40, 20),
        b("星期一", 110, 0, 170, 20),
        b("星期二", 210, 0, 270, 20),
        b("星期三", 310, 0, 370, 20)
    )

    @Test
    fun `同一格的多行文字合并成一个单元格`() {
        val blocks = header + listOf(
            b("1-2", 0, 40, 40, 60),
            b("高等数学", 110, 40, 170, 60),
            b("张伟", 110, 62, 150, 80),
            b("1-16周", 110, 82, 170, 100),
            // 下一个节次行，间距明显更大
            b("3-4", 0, 160, 40, 180),
            b("大学物理", 210, 160, 270, 180)
        )
        val grid = OcrTableParser().toGrid(blocks)
        assertTrue("应当至少有表头 + 两行", grid.size >= 3)

        val cell = grid[1][1]
        assertTrue("课名要在格子里：$cell", cell.contains("高等数学"))
        assertTrue("教师要在同一格：$cell", cell.contains("张伟"))
        assertTrue("周次要在同一格：$cell", cell.contains("1-16周"))

        // 第二行
        assertEquals("3-4", grid[2][0].trim())
        assertTrue(grid[2][2].contains("大学物理"))
    }

    @Test
    fun `没有星期表头就不硬猜`() {
        val blocks = listOf(
            b("高等数学", 0, 0, 60, 20),
            b("张伟", 0, 22, 40, 40),
            b("1-16周", 0, 42, 60, 60),
            b("大学物理", 0, 80, 60, 100)
        )
        assertTrue(OcrTableParser().toGrid(blocks).isEmpty())
    }

    @Test
    fun `块太少直接返回空`() {
        assertTrue(OcrTableParser().toGrid(listOf(b("星期一", 0, 0, 40, 20))).isEmpty())
    }
}
