package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.GridExtract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * XLSX 表格提取。
 *
 * xlsx 本质是 zip + XML，用 `java.util.zip` 直接读，不引 Apache POI（10MB+）。
 * 这里用真实的最小 xlsx 验证三个必踩的坑：
 * 1. `t="s"` 的值是 sharedStrings 下标，不查表会读成数字；
 * 2. 空单元格被省略，必须按 `r="C7"` 的列号定位；
 * 3. 合并单元格要展开，否则表头只出现在第一列。
 */
class XlsxExtractTest {

    private fun load(name: String): ByteArray =
        javaClass.classLoader!!.getResourceAsStream("fixtures/$name")!!.readBytes()

    @Test
    fun `读取 sharedStrings 而非下标`() {
        val grid = GridExtract.fromXlsx(load("simple.xlsx"))
        assertTrue("应解析出内容", grid.isNotEmpty())
        // 第一行 A1 是 sharedStrings[0] = 星期一
        assertEquals("星期一", grid[0][0])
        // B1 是 sharedStrings[1] = 星期二
        assertEquals("星期二", grid[0][1])
    }

    @Test
    fun `数字单元格原样保留`() {
        val grid = GridExtract.fromXlsx(load("simple.xlsx"))
        // A2 是数字 1（没有 t 属性）
        assertEquals("1", grid[1][0])
    }

    @Test
    fun `合并单元格展开到每一列`() {
        val grid = GridExtract.fromXlsx(load("simple.xlsx"))
        // B1:C1 合并，两列都应有「星期二」
        assertEquals("星期二", grid[0][1])
        assertEquals("星期二", grid[0][2])
    }

    @Test
    fun `行是等宽的矩形`() {
        val grid = GridExtract.fromXlsx(load("simple.xlsx"))
        assertTrue("至少两行", grid.size >= 2)
        val w = grid[0].size
        val bad = grid.mapIndexed { i, r -> i to r.size }.filter { it.second != w }
        assertTrue("每行宽度应一致（首行 ），不符的行: $bad", bad.isEmpty())
    }

    /**
     * **空单元格被省略时的列对齐**。
     *
     * xlsx 里没有值的格直接不写 `<c>`。如果按「出现顺序」累加列号，
     * 后面所有列都会左移 —— 表现为「课程名跑到星期一去了」，且很难看出是解析问题。
     * 必须按 `r="C2"` 里的字母定位。
     */
    @Test
    fun `缺格时后续列不会左移`() {
        val grid = GridExtract.fromXlsx(load("holes.xlsx"))
        // 第 2 行：A2=1，B2 缺失，C2=末列
        assertEquals("A2", "1", grid[1][0])
        assertEquals("B2 缺失应留空", "", grid[1][1])
        assertEquals("C2 不能左移到 B 列", "末列", grid[1][2])
    }

    /**
     * 端到端：xlsx 表格 → 网格 → 课程草稿。
     *
     * 前面的测试只验证「格子内容对」，这条验证「能变成课程」。
     * 课表 xlsx 的形状是「第一列节次、第一行星期、交叉处课程名」，
     * 这正是 [TableGridParser] 处理的形态。
     */
    @Test
    fun `课表 xlsx 能解析出课程与星期节次`() {
        val grid = GridExtract.fromXlsx(load("schedule.xlsx"))
        assertTrue("应读到网格", grid.size >= 2)
        assertEquals("表头应是星期一", "星期一", grid[0][1])

        val parsed = com.kexi.timetable.importer.parser.TableGridParser(25, 15, null).parse(grid)
        val names = parsed.drafts.map { it.name }.filter { it.isNotBlank() }
        assertTrue("应解析出课程，实际: $names", names.isNotEmpty())
        assertTrue("应包含高等数学，实际: $names", names.any { it.contains("高等数学") })
    }

    /**
     * **第一张工作表是「说明」时，要能读到第二张的课表。**
     *
     * 教务系统导出的 xlsx 十有八九第一张是填表须知。原实现按 zip 条目顺序取
     * 「第一张 sheet」，读到空表就报「xlsx 里没有读到表格」——用户会以为文件坏了。
     * 正确顺序只写在 `xl/workbook.xml` 的 `<sheets>` 里，通过 r:id 跳 rels 才能拿到。
     */
    @Test
    fun `第一张是说明表时读取第二张课表`() {
        val grid = GridExtract.fromXlsx(load("multi_sheet.xlsx"))
        assertTrue("应读到课表而不是说明表，实际: $grid", grid.size >= 2)
        assertEquals("表头应是节次", "节次", grid[0][0])
        assertEquals("表头应是星期一", "星期一", grid[0][1])
        assertTrue(
            "应读到高等数学，实际: ${grid.flatten()}",
            grid.flatten().any { it.contains("高等数学") }
        )
    }

    /**
     * 第一张表被隐藏（state="hidden"）时，跳过它取下一张。
     *
     * 样本里的隐藏表**本身也是完整课表**（「草稿」，有星期表头和课程），
     * 所以只有真正读了 state 属性才会跳过它。若隐藏表只是一格「内部用」，
     * 就算完全不判断 hidden，也会被「像不像课表」的兜底逻辑挡住 —— 那是假测试。
     */
    @Test
    fun `跳过隐藏的工作表`() {
        val flat = GridExtract.fromXlsx(load("hidden_first.xlsx")).flatten()
        assertTrue("应读到正式课表的课程，实际: $flat", flat.any { it.contains("数据结构") })
        assertTrue(
            "隐藏的「草稿」表不该被读到，实际: $flat",
            flat.none { it.contains("草稿课程") }
        )
    }

    /**
     * **工作表顺序以 workbook.xml 为准，不是 zip 里文件的先后。**
     *
     * 这个样本里两张表都长得像课表（第1周 / 第2周），zip 里 `sheet1.xml` 装的是
     * **第2周**，而 `workbook.xml` 声明的第一张是第1周。按 zip 顺序取就会读到错误的表。
     * 上一版只测「说明表 vs 课表」，那种情况下两张表内容差异太大，
     * 任何取法都能被后续的「像不像课表」判断兜住，抓不到顺序缺陷。
     */
    @Test
    fun `多张课表时按 workbook 声明顺序取第一张`() {
        val grid = GridExtract.fromXlsx(load("weekly_order.xlsx"))
        assertTrue(
            "应读到第1周的表，实际: ${grid.flatten()}",
            grid.flatten().any { it.contains("第一周课程") }
        )
    }

    /**
     * `workbook.xml.rels` 里 `Id` 与 `Target` 的属性顺序不固定。
     *
     * 样本是 [weekly_order] 的同一份文件，只把 `Id` 挪到 `Target` **前面**。
     * 用「两张都是课表」的样本而不是「说明 + 课表」，是因为后者即使 rels
     * 解析全失败，按文件名兜底也能撞对答案，测不出属性顺序的依赖。
     */
    @Test
    fun `rels 属性顺序颠倒也能解析`() {
        val flat = GridExtract.fromXlsx(load("rels_reordered.xlsx")).flatten()
        assertTrue(
            "应读到第1周的表（顺序由 rels 映射决定），实际: $flat",
            flat.any { it.contains("第一周课程") }
        )
    }
}
