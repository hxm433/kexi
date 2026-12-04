package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.importer.parser.ChineseCsvParser
import com.kexi.timetable.importer.parser.CsvParser
import com.kexi.timetable.importer.parser.DocxParser
import com.kexi.timetable.importer.parser.DraftValidator
import com.kexi.timetable.importer.parser.HtmlTableParser
import com.kexi.timetable.importer.parser.IcsParser
import com.kexi.timetable.importer.parser.SemanticListParser
import com.kexi.timetable.importer.parser.ShareTextParser
import com.kexi.timetable.importer.parser.WakeUpCsvParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/**
 * 解析层 golden 守卫（行为等价重写 · P0-4）。
 *
 * 现有 [FixtureParseSweepTest] 只断言「字段合法」（课名非空、节次不越界），
 * 不锁「解析成了什么」。重写解析器时，把「高等数学 周一 1-2 节 1-16 周」改成
 * 「高等数学 周一 1-2 节 1-8 周」照样能过——这是等值重写最危险的空档。
 *
 * 本测试把 24 份样本里 **JVM 可跑的那部分**（20 份：html/csv/tsv/ics/docx/txt，
 * 不含 2 份 PDF 与 2 张图片，它们依赖 Android 侧的 PDFBox / ML Kit）的解析结果
 * 逐字段拍成快照：课名、教师、教室、星期、节次、周次、置信度、疑点、警告文案。
 *
 * 更新快照（仅在【有意】改变解析结果时用，且必须写进交付说明）：
 *   KEXI_GOLDEN_UPDATE=1 ./gradlew.bat :app:testDebugUnitTest --offline --tests '*ParserGoldenTest*'
 *
 * 目录：`app/src/test/resources/golden/`
 */
class ParserGoldenTest {

    private val totalWeeks = 20
    private val maxSection = 12
    private val scheme = SectionScheme(
        name = "默认", uniform = true, firstStartMinute = 8 * 60,
        sectionMinutes = 45, breakMinutes = 10, slotCount = maxSection
    )

    /** 与 `FixtureParseSweepTest.parseText` 同一判定顺序；顺序变了本测试会直接报错而不是静默变结果。 */
    private fun parseText(name: String): ParsedSchedule? {
        val text = Fixtures.text(name)
        if (text.contains("BEGIN:VCALENDAR", ignoreCase = true)) {
            return IcsParser(LocalDate.of(2026, 9, 7), totalWeeks, scheme, maxSection)
                .parse(text).validated()
        }
        val trimmed = text.trimStart().removePrefix("\uFEFF")
        if (trimmed.startsWith("<") || text.contains("<table", ignoreCase = true)) {
            val r = HtmlTableParser(totalWeeks, maxSection, scheme).parse(text)
            if (!r.isEmpty) return r.validated()
        }
        val chain = listOf(
            ShareTextParser(totalWeeks),
            WakeUpCsvParser(totalWeeks),
            ChineseCsvParser(totalWeeks),
            CsvParser(totalWeeks),
            SemanticListParser(totalWeeks)
        )
        for (p in chain) {
            if (!p.canParse(text)) continue
            val r = p.parse(text)
            if (!r.isEmpty) return r.validated()
        }
        return null
    }

    private fun ParsedSchedule.validated(): ParsedSchedule =
        copy(drafts = DraftValidator(totalWeeks, maxSection).validate(drafts))

    private fun esc(s: String): String =
        s.replace("\\", "\\\\").replace("|", "\\|").replace("\n", "\\n").replace("\r", "")

    /**
     * 规范化文本：字段全展开，一行一个时段，**保持解析器产出的顺序**
     * （顺序决定落库 id 与校对页列表，本身就是行为）。
     */
    private fun canon(s: ParsedSchedule?): String {
        if (s == null) return "# NO-MATCH\n"
        val sb = StringBuilder()
        sb.append("# source=").append(s.source.ifEmpty { "-" })
            .append(" drafts=").append(s.drafts.size)
            .append(" green=").append(s.greenCount)
            .append(" yellow=").append(s.yellowCount)
            .append(" red=").append(s.redCount)
            .append(" warnings=").append(s.warnings.size)
            .append('\n')
        s.warnings.forEach { w ->
            sb.append("# warn ").append(w.index).append('|').append(esc(w.message)).append('\n')
        }
        s.drafts.forEach { d ->
            sb.append(esc(d.name)).append('|')
                .append(esc(d.teacher)).append('|')
                .append(esc(d.room)).append('|')
                .append("day=").append(d.dayOfWeek).append('|')
                .append("sec=").append(d.startSection).append('-').append(d.endSection).append('|')
                .append("weeks=").append(d.weeks.sorted().joinToString(",")).append('|')
                .append(d.confidence.name).append('|')
                .append("selected=").append(d.selected).append('|')
                .append("issues=").append(d.issues.joinToString(";") { esc(it) })
                .append('\n')
        }
        return sb.toString()
    }

    /** JVM 侧能跑的样本：排除 PDF（PDFBox Android）与图片（ML Kit）。 */
    private fun jvmFixtures(): List<String> = Fixtures.names().filter {
        it.substringAfterLast('.', "").lowercase() in
            setOf("html", "htm", "txt", "csv", "tsv", "ics", "docx", "json")
    }

    private fun parseFixture(name: String): ParsedSchedule? = when (name.substringAfterLast('.')) {
        "docx" -> DocxParser(totalWeeks, maxSection, scheme).parse(Fixtures.bytes(name)).validated()
        else -> parseText(name)
    }

    private val goldenDir = File("src/test/resources/golden")

    @Test
    fun `20 份样本的解析结果与 golden 逐字段一致`() {
        val names = jvmFixtures()
        assertEquals("JVM 可跑样本数量变了（新增/删除样本会改变样本清单本身）", 20, names.size)
        assertTrue("golden 目录不存在：${goldenDir.absolutePath}", goldenDir.isDirectory)

        val update = System.getenv("KEXI_GOLDEN_UPDATE") == "1"
        val mismatches = ArrayList<String>()

        for (name in names) {
            val actual = canon(parseFixture(name))
            val f = File(goldenDir, "${name.substringBeforeLast('.')}.txt")
            if (!f.exists()) {
                if (update) {
                    f.writeText(actual, Charsets.UTF_8)
                    continue
                }
                mismatches += "$name：golden 缺失（${f.path}）"
                continue
            }
            val expected = f.readText(Charsets.UTF_8).replace("\r\n", "\n")
            if (expected == actual) continue
            if (update) {
                f.writeText(actual, Charsets.UTF_8)
                continue
            }
            mismatches += "$name：${firstDiff(expected, actual)}"
        }

        if (mismatches.isNotEmpty()) {
            val sb = StringBuilder()
            sb.append("解析结果与 golden 不一致（共 ${mismatches.size} 份）。\n")
            sb.append("若这是【有意】的行为变更，请先确认它符合 01-不变性清单 INV-D-05，\n")
            sb.append("再用 KEXI_GOLDEN_UPDATE=1 更新快照，并在交付说明里写明改了哪几门课。\n\n")
            mismatches.forEach { sb.append("  · ").append(it).append('\n') }
            throw AssertionError(sb.toString())
        }
    }

    @Test
    fun `解析器链顺序与分发顺序未被改动`() {
        val src = File("src/main/java/com/kexi/timetable/importer/ImportTextPipeline.kt")
        assertTrue("找不到 ImportTextPipeline.kt（工作目录=${File(".").absolutePath}）", src.isFile)
        val text = src.readText()

        // 只在 parseTextContent 函数体内找（函数体到文件末尾），
        // 避免命中 companion object 里的常量声明顺序
        val t0 = text.indexOf("suspend fun parseTextContent")
        assertTrue("parseTextContent 不见了", t0 > 0)
        val textBody = text.substring(t0)

        // 1) 文本分发顺序：HTML → ICS → 解析器链
        val iHtml = textBody.indexOf("SOURCE_HTML")
        val iIcs = textBody.indexOf("SOURCE_ICS")
        val iChain = textBody.indexOf("parsers(e.totalWeeks, pack)")
        assertTrue("HTML 分发分支缺失", iHtml > 0)
        assertTrue("ICS 必须在解析器链之前（顺序即行为）", iHtml < iIcs && iIcs < iChain)

        // 2) 链内容与顺序逐项锁定（注册表函数体内的构造顺序）
        val regStart = text.indexOf("private fun parsers(")
        assertTrue("解析器注册表不见了", regStart > 0)
        val block = text.substring(regStart)
        val order = Regex("""(ShareTextParser|WakeUpCsvParser|ChineseCsvParser|CsvParser|SemanticListParser)\(""")
            .findAll(block).map { it.groupValues[1] }.toList()
        assertEquals(
            "解析器链顺序被改动（顺序即行为：同一份文件会命中不同解析器）",
            listOf(
                "ShareTextParser", "WakeUpCsvParser", "ChineseCsvParser",
                "CsvParser", "SemanticListParser"
            ),
            order
        )

        // 3) 字节入口的魔数判定顺序：ZIP(docx) → OLE2(老 doc) → PDF → 图片
        val fileSrc = File("src/main/java/com/kexi/timetable/importer/ImportFilePipeline.kt")
        assertTrue("找不到 ImportFilePipeline.kt（工作目录=${File(".").absolutePath}）", fileSrc.isFile)
        val fileText = fileSrc.readText()
        val b0 = fileText.indexOf("suspend fun parseFileBytes")
        assertTrue("parseFileBytes 不见了", b0 > 0)
        val byteBody = fileText.substring(b0, fileText.indexOf("private fun isImage", b0))
        val iZip = byteBody.indexOf("0x50.toByte()")
        val iOle = byteBody.indexOf("0xD0.toByte()")
        val iPdf = byteBody.indexOf("engine.isPdf(bytes)")
        val iImg = byteBody.indexOf("isImage(bytes)")
        assertTrue("ZIP(docx) 判定缺失", iZip > 0)
        assertTrue("判定顺序必须是 docx → OLE2 → PDF → 图片，实得 $iZip/$iOle/$iPdf/$iImg",
            iZip < iOle && iOle < iPdf && iPdf < iImg)
    }

    private fun firstDiff(expected: String, actual: String): String {
        val e = expected.split("\n")
        val a = actual.split("\n")
        val n = maxOf(e.size, a.size)
        for (i in 0 until n) {
            val le = e.getOrNull(i)
            val la = a.getOrNull(i)
            if (le != la) {
                return "第 ${i + 1} 行\n      期望: ${le ?: "<无>"}\n      实得: ${la ?: "<无>"}"
            }
        }
        return "内容相同但行尾/编码不同"
    }
}
