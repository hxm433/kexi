package com.kexi.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 导入落库的**原子性**守卫。
 *
 * 为什么需要它：这是本项目最容易被无意破坏的一条约束，而且破坏后**没有编译错误**。
 *
 * 历史问题：原来是「先 `createImportBatch`，再循环 `saveCourseInBatch`」——
 * 三步各自独立提交。第 K 门课失败时：
 *  - 前 K-1 门已经进了课表，而界面提示「导入失败」；
 *  - 用户以为没导进去，实际课表已经被改了一半；
 *  - 批次记录的 `courseCount` 是总门数，与实际入库数对不上，
 *    导入历史显示一个不存在的条数，撤销也只删得掉已入库的那几门。
 *
 * 正确形态：批次记录 + 全部课程在**同一个** `withTransaction` 里。
 *
 * 为什么用源码断言而不是行为测试：`confirm` 需要 Room 实例，项目只有纯 JVM 测试
 * （`testImplementation` 仅 junit + org.json），引入 Robolectric 属新增依赖。
 * 与 [DbMigrationGuardTest] 同样的取舍：锁住「结构事实」，而不是执行它。
 */
class ImportAtomicityGuardTest {

    private val repoFile = File("src/main/java/com/kexi/timetable/data/repo/KexiRepository.kt")
    private val importFile = File("src/main/java/com/kexi/timetable/importer/ImportRepository.kt")

    @Test
    fun `批次与课程在同一个事务里提交`() {
        val t = repoFile.readText()
        val start = t.indexOf("suspend fun commitImportBatch")
        assertTrue("commitImportBatch 不见了（导入落库的唯一入口）", start > 0)
        // 函数体到下一个顶层 suspend fun 之间
        val end = t.indexOf("\n    suspend fun ", start + 10).let { if (it < 0) t.length else it }
        val body = t.substring(start, end)

        assertTrue("commitImportBatch 必须开事务", body.contains("db.withTransaction"))
        assertTrue(
            "批次插入必须在事务内（否则课程回滚了批次还在）",
            body.contains("insertBatch")
        )
        assertTrue(
            "课程写入必须复用 saveCourseInternal 并带上同一个 batchId",
            body.contains("saveCourseInternal") && body.contains("importBatchId = batchId")
        )
    }

    /**
     * 调用方必须一次提交整批，不能退回「先建批次、再逐门提交」。
     *
     * 这条是真正的回归护栏：只要有人把 `confirm` 改回循环调用单门写入，
     * 原子性就没了，而编译和单测都不会报错。
     */
    /** 去掉行注释，避免「注释里提到旧方法名」被误判为仍在调用。 */
    private fun stripLineComments(s: String): String =
        s.lineSequence()
            .map { line ->
                val i = line.indexOf("//")
                if (i < 0) line else line.substring(0, i)
            }
            .joinToString("\n")

    @Test
    fun `导入 confirm 不逐门提交`() {
        val t = importFile.readText()
        val start = t.indexOf("suspend fun confirm(")
        assertTrue("confirm 不见了", start > 0)
        val end = t.indexOf("\n    ", t.indexOf("return ImportCommitResult", start))
        // 必须剥注释：KDoc 里会解释「原实现是循环 saveCourseInBatch」，
        // 那是历史说明，不是当前调用。
        val body = stripLineComments(t.substring(start, if (end < 0) t.length else end))

        assertTrue("confirm 必须走 commitImportBatch", body.contains("repo.commitImportBatch"))
        assertTrue(
            "confirm 里不应再出现逐门提交的 saveCourseInBatch —— 那会让部分课程先落库",
            !body.contains("saveCourseInBatch")
        )
        assertTrue(
            "confirm 里不应再单独调 createImportBatch —— 批次必须与课程同事务",
            !body.contains("createImportBatch")
        )
    }

    @Test
    fun `被取代的两个方法已删除`() {
        val t = repoFile.readText()
        // 只允许出现在注释里（解释历史），不允许再有函数定义
        assertTrue(
            "createImportBatch 已被 commitImportBatch 取代，不应再存在定义",
            !Regex("""suspend fun createImportBatch""").containsMatchIn(t)
        )
        assertTrue(
            "saveCourseInBatch 已被 commitImportBatch 取代，不应再存在定义",
            !Regex("""suspend fun saveCourseInBatch""").containsMatchIn(t)
        )
    }

    @Test
    fun `saveCourses 仍支持传入批次`() {
        val t = repoFile.readText()
        val m = Regex("""suspend fun saveCourses\s*\(([\s\S]{0,200}?)\)""").find(t)
        assertTrue("saveCourses 不见了", m != null)
        assertTrue(
            "批量保存必须能带 importBatchId，否则「插入午休」之外的批量场景又会退回逐门提交",
            m!!.groupValues[1].contains("importBatchId")
        )
        assertEquals("saveCourses 的参数顺序不应变化（items 在前）",
            true, m.groupValues[1].trimStart().startsWith("items"))
    }
}