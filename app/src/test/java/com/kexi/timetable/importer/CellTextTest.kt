package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.isMetaFragment
import com.kexi.timetable.importer.parser.parseCellText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 单元格切段。
 *
 * 这是整个表格解析里最容易出错的一层 —— 真实教务格子的形态太多：
 * 换老师换教室、一格多课、周次在前、同行多字段、被切碎的元数据。
 */
class CellTextTest {

    private fun one(text: String) = parseCellText(text, 25)

    @Test
    fun `课名 教师 周次 教室 四行`() {
        val list = one(
            """
            高等数学
            张伟
            1-16周
            教三201
            """.trimIndent()
        )
        assertEquals(1, list.size)
        assertEquals("高等数学", list[0].name)
        assertEquals("张伟", list[0].teacher)
        assertEquals("教三201", list[0].room)
        assertEquals((1..16).toList(), list[0].weeks)
    }

    @Test
    fun `换老师换教室 拆成两段 课名相同`() {
        val list = one(
            """
            高等数学(上)
            张伟
            1-6周
            教三201
            7-16周
            李娜
            教三305
            """.trimIndent()
        )
        assertEquals(2, list.size)
        assertEquals("高等数学(上)", list[0].name)
        assertEquals("张伟", list[0].teacher)
        assertEquals("教三201", list[0].room)
        assertEquals((1..6).toList(), list[0].weeks)

        assertEquals("高等数学(上)", list[1].name)
        assertEquals("李娜", list[1].teacher)
        assertEquals("教三305", list[1].room)
        assertEquals((7..16).toList(), list[1].weeks)
    }

    @Test
    fun `一格两门课`() {
        val list = one(
            """
            1-8周 大学化学 冯雪 化学楼305
            9-16周 化学实验 冯雪 化学楼B01
            """.trimIndent()
        )
        assertEquals(2, list.size)
        assertEquals("大学化学", list[0].name)
        assertEquals("化学实验", list[1].name)
    }

    @Test
    fun `周次在前 课名在后`() {
        val list = one("1-16周(单) 军事理论 郑军 文科楼201")
        assertEquals(1, list.size)
        assertEquals("军事理论", list[0].name)
        assertEquals("郑军", list[0].teacher)
        assertEquals("文科楼201", list[0].room)
        assertEquals(listOf(1, 3, 5, 7, 9, 11, 13, 15), list[0].weeks)
    }

    @Test
    fun `教室不能抢走课名`() {
        // 早先按「最长的 token」猜课名，把「腾讯会议」当成了课名
        val list = one("1-16周 创新创业基础 线上 腾讯会议")
        assertEquals(1, list.size)
        assertEquals("创新创业基础", list[0].name)
    }

    @Test
    fun `教务带标签格式`() {
        val list = one(
            """
            高等数学（AII）★
            (1-2节)1-16周/校区:抚州本部/场地:2-217/教师:童怀水
            """.trimIndent()
        )
        assertEquals(1, list.size)
        // ★ 是「精品课」标记，落库时去掉更干净
        assertEquals("高等数学（AII）", list[0].name)
        assertEquals("童怀水", list[0].teacher)
        assertEquals("2-217", list[0].room)
        assertEquals(1..2, list[0].range)
    }

    @Test
    fun `元数据残片不算课名`() {
        assertTrue(isMetaFragment("/场地:1-216/教师:汪国华"))
        assertTrue(isMetaFragment("场地:2-217"))
        assertTrue(isMetaFragment("教学班组成"))
        assertTrue(isMetaFragment("1-16"))
        assertFalse(isMetaFragment("高等数学"))
        assertFalse(isMetaFragment("形势与政策"))
    }

    @Test
    fun `课名带节次标记会被剥掉`() {
        val list = one("大学物理(3-4节)\n1-16周\n钱明\n物理楼102")
        assertEquals("大学物理", list[0].name)
        assertEquals(3..4, list[0].range)
    }

    @Test
    fun `空白与纯符号返回空`() {
        assertEquals(0, one("   ").size)
        assertEquals(0, one("---").size)
    }

    @Test
    fun `没有周次时不猜 交给上层用默认值`() {
        val list = one("线性代数\n周敏\n教二105")
        assertEquals(1, list.size)
        assertEquals("线性代数", list[0].name)
        assertNull(list[0].weeks)
    }

    // ---------------- 正则回溯护栏（本轮修复） ----------------

    /**
     * 超长「像周次但没有『周』字」的文本**不能把进程打崩**。
     *
     * `WEEK_RANGE` 含嵌套量词（数字 → 可选区间后缀 → 可选逗号列表）。
     * 在「1,1,1,…」这种没有结尾「周」的输入上会深度回溯：
     * 实测 2400 字符（n≈1200 个「1,」）直接 `StackOverflowError` —— 不是慢，是崩。
     *
     * 触发路径真实存在：`ImportRepository.draftsFromColumnCells` 会把**整列**文本
     * 交给 `parseCellText`，一列 8 节课的 OCR 文本很容易超过该长度。
     */
    @Test
    fun `超长伪周次文本不崩溃`() {
        val pathological = "1,".repeat(3000)          // 6000 字符，无「周」字
        // 修复前：StackOverflowError（连断言都跑不到）
        val list = runCatching { one(pathological) }
        assertTrue("不应抛任何异常，实际：${list.exceptionOrNull()}", list.isSuccess)
        // 也不应凭空造出周次
        assertTrue("这种输入不该解析出周次", list.getOrNull()?.all { it.weeks == null } != false)
    }

    @Test
    fun `超长文本里末尾的合法周次仍能解析`() {
        val long = "备注内容".repeat(600) + " 1-16周"
        val list = one(long)
        assertEquals(1, list.size)
        assertEquals((1..16).toList(), list[0].weeks)
    }

    @Test
    fun `短文本解析路径未受影响`() {
        // 护栏只在超过阈值时生效，这些是原有行为
        assertEquals((1..16).toList(), one("高数\n1-16周")[0].weeks)
        // 「(单)」是单周标记，不是区间 —— 应为 1,3,5,7
        assertEquals(listOf(1, 3, 5, 7), one("高数\n1-8周(单)")[0].weeks)
        assertEquals(listOf(1, 3, 5), one("高数\n1、3、5周")[0].weeks)
    }

}
