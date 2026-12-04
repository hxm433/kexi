package com.kexi.timetable.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 数据库结构与迁移守卫（行为等价重写 · P0-6）。
 *
 * 为什么必须锁：`kexi.db` v3 里是用户真实的课表，迁移写错一次就是静默清库。
 * 现存的 `MIGRATION_1_2` / `MIGRATION_2_3` 是硬契约（INV-C-01/C-02），
 * 而 `fallbackToDestructiveMigration()` 又在兜底——它一旦被触发，用户数据直接没。
 *
 * 本测试做三件事：
 *  1. 把两条迁移的 SQL 逐条快照，任何字符改动都会失败；
 *  2. 用 `app/schemas/3.json`（Room 导出的权威 schema）反查 `calendar_event`
 *     的列集合，确认迁移建出来的表与 schema 一致（防止迁移漏列）；
 *  3. 锁住 `version = 3` / `NAME = "kexi.db"` / 破坏性兜底 / `exportSchema` 四项结构事实。
 *
 * 更新快照（仅在有意改迁移时）：KEXI_GOLDEN_UPDATE=1
 */
class DbMigrationGuardTest {

    private val srcDir = File("src/main/java/com/kexi/timetable/data/db")
    private val dbFile = File(srcDir, "AppDatabase.kt")
    private val schemaFile = File("schemas/com.kexi.timetable.data.db.AppDatabase/3.json")
    private val golden = File("src/test/resources/golden/db-migrations.txt")
    private val update = System.getenv("KEXI_GOLDEN_UPDATE") == "1"

    private fun literals(s: String): List<String> =
        Regex(""""(?:[^"\\]|\\.)*"""").findAll(s).map { it.value.trim('"') }.toList()

    /**
     * 从源码里按顺序抽出**完整 SQL 语句**。
     *
     * 迁移里的长 SQL 是 Kotlin 字符串拼接（`"..." + "..."`），直接按字面量抓会碎成片段、
     * 且金标文件不可读。这里以 `db.execSQL(` 为分隔：每一段内的字面量按序拼回去，
     * 就是一条完整语句。
     */
    private fun sqlStatements(block: String): List<String> =
        block.split("db.execSQL(").drop(1)
            .map { callBody(it) }          // 精确截到本次调用的收尾括号
            .map { literals(it).joinToString("") }
            .filter { it.contains("CREATE TABLE") || it.contains("CREATE INDEX") || it.startsWith("UPDATE ") }

    /**
     * 取出 `db.execSQL(...)` 括号内的内容。
     *
     * 用字符扫描而不是按行截断：单行调用与多行拼接都要正确，且注释里出现的
     * `"null"` 之类示例字符串不能被吞进来（那会污染迁移金标）。
     */
    private fun callBody(s: String): String {
        var i = 0
        var depth = 1     // 开头的 `(` 已被 split 消费
        var inStr = false
        while (i < s.length) {
            val c = s[i]
            if (inStr) {
                if (c == '\\') i++ else if (c == '"') inStr = false
            } else {
                when (c) {
                    '"' -> inStr = true
                    '(' -> depth++
                    ')' -> {
                        depth--
                        if (depth == 0) return s.substring(0, i)
                    }
                }
            }
            i++
        }
        return s
    }

    private fun migrations(): Pair<List<String>, List<String>> {
        val text = dbFile.readText()
        val i1 = text.indexOf("private val MIGRATION_1_2")
        val i2 = text.indexOf("private val MIGRATION_2_3")
        assertTrue("MIGRATION_1_2 不见了", i1 > 0)
        assertTrue("MIGRATION_2_3 不见了", i2 > i1)
        return sqlStatements(text.substring(i1, i2)) to sqlStatements(text.substring(i2))
    }

    @Test
    fun `迁移 SQL 与 golden 完全一致`() {
        val (m12, m23) = migrations()
        assertEquals("MIGRATION_1_2 的语句数变了", 2, m12.size)
        assertEquals("MIGRATION_2_3 的语句数变了", 9, m23.size)

        val canon = StringBuilder()
        m12.forEach { canon.append("1_2|").append(it).append('\n') }
        m23.forEach { canon.append("2_3|").append(it).append('\n') }
        val actual = canon.toString()

        if (!golden.exists()) {
            if (update) {
                golden.parentFile?.mkdirs()
                golden.writeText(actual, Charsets.UTF_8)
                return
            }
            throw AssertionError("golden 缺失：${golden.path}（用 KEXI_GOLDEN_UPDATE=1 生成）")
        }
        val expected = golden.readText(Charsets.UTF_8).replace("\r\n", "\n")
        if (expected == actual) return
        if (update) {
            golden.writeText(actual, Charsets.UTF_8)
            return
        }
        val e = expected.split("\n")
        val a = actual.split("\n")
        for (i in 0 until maxOf(e.size, a.size)) {
            if (e.getOrNull(i) != a.getOrNull(i)) {
                throw AssertionError(
                    "迁移 SQL 被改动（用户数据风险，必须走 INV-C-02 评审）。\n" +
                        "  第 ${i + 1} 行\n  期望: ${e.getOrNull(i)}\n  实得: ${a.getOrNull(i)}"
                )
            }
        }
        throw AssertionError("迁移 SQL 内容相同但行尾不同")
    }

    @Test
    fun `迁移建出的 calendar_event 与 schema 3json 列一致`() {
        assertTrue("找不到 ${schemaFile.absolutePath}（Room exportSchema 产物）", schemaFile.isFile)
        val root = JSONObject(schemaFile.readText(Charsets.UTF_8))
        val db = root.getJSONObject("database")
        assertEquals("schema 版本必须是 3", 3, db.getInt("version"))

        val entities = db.getJSONArray("entities")
        val tables = HashMap<String, Set<String>>()
        val indexes = HashSet<String>()
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            val cols = HashSet<String>()
            val fields = e.getJSONArray("fields")
            for (j in 0 until fields.length()) cols += fields.getJSONObject(j).getString("columnName")
            tables[table] = cols
            val idx = e.optJSONArray("indices")
            if (idx != null) for (j in 0 until idx.length()) {
                indexes += idx.getJSONObject(j).getString("name")
            }
        }

        assertEquals(
            "表集合变了（新增/删除表必须先评估迁移）",
            setOf(
                "semester", "timetable", "section_scheme", "section_slot", "course",
                "course_time", "day_exception", "import_batch", "calendar_event"
            ),
            tables.keys
        )

        val (m12, _) = migrations()
        val ddl = m12.first { it.contains("CREATE TABLE") }
        val cols = Regex("""`(\w+)`\s+(?:INTEGER|TEXT|REAL)""").findAll(ddl)
            .map { it.groupValues[1] }.toSet()
        assertEquals(
            "MIGRATION_1_2 建出的列与 schema/3.json 不一致（漏列会导致升级后崩溃）",
            tables["calendar_event"],
            cols
        )

        val idxDdl = m12.first { it.contains("CREATE INDEX") }
        val idxName = Regex("""CREATE INDEX IF NOT EXISTS `([^`]+)`""").find(idxDdl)!!.groupValues[1]
        assertTrue(
            "索引名与 schema 不一致：$idxName 不在 $indexes",
            indexes.contains(idxName)
        )
    }

    @Test
    fun `数据库结构四项硬事实`() {
        val text = dbFile.readText()
        assertTrue("db 版本必须保持 3", Regex("""version\s*=\s*3""").containsMatchIn(text))
        assertTrue("库名必须保持 kexi.db", text.contains("""const val NAME = "kexi.db""""))
        assertTrue(
            "破坏性兜底的存在与否本身就是行为（INV-C-02）：当前存在，不得擅自删除",
            text.contains("fallbackToDestructiveMigration()")
        )
        assertTrue("exportSchema 必须保持开启（schema 是迁移对照的唯一真值）",
            Regex("""exportSchema\s*=\s*true""").containsMatchIn(text))

        val daoCount = Regex("""abstract fun \w+Dao\(\): \w+Dao""").findAll(text).count()
        assertEquals("DAO 数量变了（9 实体 7 DAO）", 7, daoCount)
    }
}
