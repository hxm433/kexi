package com.kexi.timetable.importer

import com.kexi.timetable.importer.parser.CellCourse
import com.kexi.timetable.importer.parseWeeks

/*
 * 【测试专用 · 对照实现】
 *
 * 2026-11-17 行为等价重写 P2-a 的基线快照：原文逐字复制自
 *   app/src/main/java/com/kexi/timetable/importer/parser/CellText.kt
 *   app/src/main/java/com/kexi/timetable/importer/parser/CsvUtil.kt
 * 只做了标识符加前缀（legacy* / LEGACY_*）；逻辑、正则、阈值、特征字表一字未改。
 *
 * 用途：ParserEquivalenceTest 里与新实现跑同一批语料、逐字段比对。
 * 纪律：不得修改本文件的任何逻辑；确认新实现稳定后，随该批提交一起删除。
 */

private val LEGACY_SECTION_RANGE = Regex("[（(]?\\s*第?\\s*(\\d{1,2})\\s*[-~—–至]\\s*(\\d{1,2})\\s*节\\s*[)）]?")
private val LEGACY_SECTION_ONE = Regex("[（(]?\\s*第\\s*(\\d{1,2})\\s*节\\s*[)）]?")
private val LEGACY_WEEK_RANGE = Regex("([0-9]{1,2}(?:\\s*[-~—–]\\s*[0-9]{1,2})?(?:\\s*[,，、]\\s*[0-9]{1,2})*)\\s*周\\s*[（(]?\\s*(单|双)?\\s*[)）]?")
private val LEGACY_ROOM_TAG = Regex("(?:场地|教室|地点|上课地点|上课教室)\\s*[:：]\\s*([^/|\\n]+)")
private val LEGACY_TEACHER_TAG = Regex("(?:教师|老师|任课教师|授课教师)\\s*[:：]\\s*([^/|\\n]+)")

/** 课程名特征字：出现这些字基本就是课名，不是人名。 */
// 注意别把常见姓氏/名字用字放进来：「郑军」的「军」曾经在这里，导致教师被当成课名
private const val LEGACY_COURSE_CHARS = "学论语理化程术育础史治策势创业设计实验分析法方概原图绘音乐美构型导训健读写作听练"

/**
 * 单元格文本 → 若干门课。
 *
 * 真实教务格子的形态是「课名 / 教师 / 周次 / 教室」多行，而且**一格可能含多个时段**：
 *
 * ```
 * 高等数学(上)
 * 张伟          ← 1-6 周的老师
 * 1-6周
 * 教三201
 * 7-16周        ← 换老师换教室
 * 李娜
 * 教三305
 * ```
 *
 * 所以不能「按行切课」，要用状态机：**周次行 / 节次行是时段边界**，
 * 边界之后先认教室、再认人名，遇到「既不是教室也不是人名」的行才开启新课。
 */
internal fun legacyParseCellText(text: String, totalWeeks: Int): List<CellCourse> {
    val lines = text.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return emptyList()

    val out = ArrayList<CellCourse>()

    var name = ""
    var teacher = ""
    var room = ""
    var weeks: List<Int>? = null
    var range: IntRange? = null
    var inMeta = false

    fun flush() {
        if (name.isBlank()) return
        val clean = name.trim('★', '☆', ' ', '　', ',', '，', '/', '-', '—')
        if (clean.isNotEmpty()) out += CellCourse(clean, teacher, room, range, weeks)
        // 同一门课可能还有下一段（换老师/换教室），课名保留，其余重置
        teacher = ""
        room = ""
        weeks = null
        range = null
    }

    for (raw in lines) {
        val line = raw.trim()
        if (line.isEmpty()) continue

        val w = legacyWeeksOf(line, totalWeeks)
        val r = legacySectionOf(line)

        // ── 时段边界：含周次或节次 ──
        if (w != null || r != null) {
            if (weeks != null || range != null) flush()
            weeks = w ?: weeks
            range = r
            // 同一行可能还带标签字段：`(1-2节)1-16周/场地:2-217/教师:童怀水`
            LEGACY_ROOM_TAG.find(line)?.groupValues?.get(1)?.trim()?.let { if (room.isBlank()) room = it }
            LEGACY_TEACHER_TAG.find(line)?.groupValues?.get(1)?.trim()?.let { if (teacher.isBlank()) teacher = it }
            // 也可能是一行里平铺多个字段：`1-8周 黄涛 教三101`
            // 甚至「周次在前」：`1-16周(单) 军事理论 郑军 文科楼201`
            val rest = line
                .replace(LEGACY_WEEK_RANGE, " ")
                .replace(LEGACY_SECTION_RANGE, " ")
                .replace(LEGACY_SECTION_ONE, " ")
                .replace(LEGACY_ROOM_TAG, " ")
                .replace(LEGACY_TEACHER_TAG, " ")
                .replace(Regex("[（(][单双]?[)）]"), " ")
            // 一行里只定一次课名：
            //   `9-16周 化学实验 冯雪 化学楼B01`      → 化学实验（新课）
            //   `1-16周 创新创业基础 线上 腾讯会议`    → 创新创业基础（腾讯会议是教室，别抢课名）
            var nameSetHere = false
            for (tok in rest.split(Regex("[\\s/|,，、]+"))) {
                val t = tok.trim()
                if (t.length < 2 || t.all { c -> c.isDigit() || c in "()-—/" }) continue
                when {
                    legacyLooksLikeRoom(t) && room.isBlank() -> room = t
                    legacyLooksLikeTeacher(t) && teacher.isBlank() -> teacher = t
                    !nameSetHere && t != name && !legacyIsMetaFragment(t) -> {
                        name = legacyStripSectionMarks(t)
                        nameSetHere = true
                    }
                }
            }
            inMeta = true
            continue
        }

        // ── 带标签的元数据行 ──
        if (line.contains("场地:") || line.contains("场地：") ||
            line.contains("教师:") || line.contains("教师：") ||
            line.contains("教室:") || line.contains("教室：")
        ) {
            LEGACY_ROOM_TAG.find(line)?.groupValues?.get(1)?.trim()?.let { if (room.isBlank()) room = it }
            LEGACY_TEACHER_TAG.find(line)?.groupValues?.get(1)?.trim()?.let { if (teacher.isBlank()) teacher = it }
            inMeta = true
            continue
        }

        // ── 课名 ──
        if (!inMeta) {
            name = legacyStripSectionMarks(line)
            inMeta = true
            continue
        }

        // ── 元数据区：教室 → 教师 → 新课名 ──
        when {
            legacyLooksLikeRoom(line) && room.isBlank() -> room = line
            legacyLooksLikeTeacher(line) && teacher.isBlank() -> teacher = line
            else -> {
                // 还没读到「(1-2节)」「1-8周」这类时段标记时，下面的行**不另起一门**：
                // 真实课表里课名常被折成两行（「高级语言程序设计」+「（C）★」、
                // 「大学生职业发展与就业」+「指导（II）★」），照原样会把一门课劈成两半，
                // 前半截没有节次 → 整门课被丢掉。带星号/括号的续行直接并回课名。
                if (range == null && weeks == null && name.isNotBlank()) {
                    // 只有当前「name」真的像个课名时才并/忽略（不含 : / 这类字段分隔符）。
                    // 否则会把新课名粘到上一门课残留的元数据行上，
                    // 变成「学班:电路分析-0004/教学班电磁学」这种名字，整门课作废。
                    val nameLooksReal = name.none { it == ':' || it == '：' || it == '/' || it == ';' }
                    if (nameLooksReal) {
                        if (line.endsWith("★") || line.endsWith("☆") ||
                            line.startsWith("（") || line.startsWith("(")
                        ) {
                            // 当前只剩一个残字（比如上一行被切成「成」）时直接换成新名字，
                            // 否则会拼出「成光学」这种课名
                            name = if (name.length <= 1) line.trimEnd('★', '☆')
                            else name + line.trimEnd('★', '☆')
                        }
                        // 其余都是课名被折行后的碎块（「班组成」「:2523…」），
                        // 还没读到节次之前不另起一门
                        inMeta = true
                        continue
                    }
                }
                flush()
                name = legacyStripSectionMarks(line)
                inMeta = true
            }
        }
    }
    flush()
    return out
}

private fun legacyStripSectionMarks(text: String): String =
    text.replace(LEGACY_SECTION_RANGE, "").replace(LEGACY_SECTION_ONE, "").trim()

internal fun legacySectionOf(text: String): IntRange? {
    LEGACY_SECTION_RANGE.find(text)?.let { m ->
        val a = m.groupValues[1].toIntOrNull() ?: return@let
        val b = m.groupValues[2].toIntOrNull() ?: return@let
        if (a in 1..30 && b in a..30) return a..b
    }
    LEGACY_SECTION_ONE.find(text)?.let { m ->
        val a = m.groupValues[1].toIntOrNull() ?: return@let
        if (a in 1..30) return a..a
    }
    return null
}

internal fun legacyWeeksOf(text: String, totalWeeks: Int): List<Int>? {
    val m = LEGACY_WEEK_RANGE.find(text) ?: return null
    val expr = m.groupValues[1] + (m.groupValues[2].takeIf { it.isNotEmpty() } ?: "")
    return parseWeeks(expr, totalWeeks)
}

/**
 * 元数据残片：`场地:2-217`、`/教师:童怀水`、`教学班组成` 这种被切碎的字段。
 * 它们不是课名，落进草稿只会让校对页变垃圾场。
 */
internal fun legacyIsMetaFragment(text: String): Boolean {
    val t = text.trim()
    if (t.isEmpty()) return true
    if (t.startsWith("/") || t.startsWith("=") || t.startsWith("|")) return true
    // 纯数字 / 数字区间（`1-16`、`201`）：OCR 把周次、教室号拆出来的残片
    if (t.matches(Regex("^[\\d\\-~—–,，.]+$"))) return true
    return LEGACY_META_TAGS.any { t.contains(it) }
}

private val LEGACY_META_TAGS = listOf(
    "场地:", "场地：", "教师:", "教师：", "教室:", "教室：", "校区:", "校区：",
    "教学班:", "教学班：", "教学班组成", "考核方式", "选课备注", "学分:", "学分：",
    "总学时", "周学时", "课程学时组成", "核方式"
)

private fun legacyLooksLikeRoom(token: String): Boolean {
    val s = token.trim()
    if (s.length !in 2..20) return false
    if (s.any { it in '\u4e00'..'\u9fff' } && s.any { it.isDigit() }) return true
    if (s.contains("楼") || s.contains("馆") || s.contains("场") || s.contains("室")) return true
    if (s.matches(Regex("[A-Za-z]{1,3}\\d{2,4}"))) return true
    return false
}

/**
 * 人名判定：2–3 个汉字、不含数字、不含课程特征字；或 2–20 位纯字母（外教）。
 *
 * 「大学物理」4 个字 → 不是人名；「热学」含「学」→ 不是人名。
 * 这两条是踩过的坑：早先按「最长的 token」猜课名，把「王兴豪」当成了课名。
 */
private fun legacyLooksLikeTeacher(token: String): Boolean {
    val s = token.trim()
    if (s.isEmpty()) return false
    if (s.matches(Regex("[A-Za-z][A-Za-z .]{1,19}"))) return true
    if (s.length !in 2..3) return false
    if (s.any { it.isDigit() }) return false
    if (s.any { it in LEGACY_COURSE_CHARS }) return false
    if (s.contains("楼") || s.contains("馆") || s.contains("场") || s.contains("室")) return false
    return s.all { it in '\u4e00'..'\u9fff' }
}

/** CSV 行切分：支持引号包裹、`""` 转义、引号内换行。 */
internal fun legacySplitCsvLine(line: String, delimiter: Char): List<String> {
    val out = ArrayList<String>()
    val sb = StringBuilder()
    var inQuote = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            inQuote && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                sb.append('"'); i++
            }
            c == '"' -> inQuote = !inQuote
            !inQuote && c == delimiter -> {
                out += sb.toString().trim(); sb.clear()
            }
            else -> sb.append(c)
        }
        i++
    }
    out += sb.toString().trim()
    return out
}

/** 按行切（把引号内的换行也考虑进去）。 */
internal fun legacySplitCsvRows(text: String, delimiter: Char): List<List<String>> {
    val rows = ArrayList<List<String>>()
    val sb = StringBuilder()
    var inQuote = false
    for (c in text) {
        when {
            c == '"' -> { inQuote = !inQuote; sb.append(c) }
            (c == '\n' || c == '\r') && !inQuote -> {
                if (sb.isNotBlank()) rows += legacySplitCsvLine(sb.toString(), delimiter)
                sb.clear()
            }
            else -> sb.append(c)
        }
    }
    if (sb.isNotBlank()) rows += legacySplitCsvLine(sb.toString(), delimiter)
    return rows
}
