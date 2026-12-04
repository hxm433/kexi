package com.kexi.timetable.importer.rule

import org.json.JSONObject

/**
 * 一种教务课表格式的**数据描述**。
 *
 * 主程序只保留通用重建逻辑（表格重建、格内切段、字段判定的算法），
 * 各教务系统的差异（表头关键词、字段标签、星期别名、节次写法、周次分隔符）
 * 由本类以数据形式提供 —— 新增格式只加一份 JSON，不改解析器代码。
 *
 * 三个语法点都已接入运行时，且都是「**规则优先、原实现兜底**」：
 *  - [dayAliases]      → [com.kexi.timetable.importer.dayIndexOf]
 *  - [sectionPatterns] → [com.kexi.timetable.importer.parser.sectionOf]
 *  - [weekSeparators]  → [com.kexi.timetable.importer.weeksOf] / [com.kexi.timetable.importer.parseWeeks]
 * [RulePack.GENERAL] 的取值与历史硬编码逐字等价（改一个字 23 份 golden 就会失败）。
 */
data class RulePack(
    val id: String,
    val name: String = id,
    /** 表头/正文关键词；命中任一即视为该格式 */
    val headerHints: List<String> = emptyList(),
    /** 星期别名 → 1..7，先按本表匹配，未命中再走旧 [com.kexi.timetable.importer.dayIndexOf] 实现 */
    val dayAliases: Map<String, Int> = emptyMap(),
    val roomTags: List<String> = DEFAULT_ROOM_TAGS,
    val teacherTags: List<String> = DEFAULT_TEACHER_TAGS,
    /**
     * 节次写法：【第N节 / N-M节 / N,M节 / 第N-M节】等，正则片段列表，按序尝试。
     *
     * 第 1 个捕获组 = 起始节，第 2 个捕获组 = 结束节（缺第 2 组视为单节）。
     * 规则包未命中时回落到原实现 —— [DEFAULT_SECTION_PATTERNS] 就是原实现本身。
     */
    val sectionPatterns: List<String> = DEFAULT_SECTION_PATTERNS,
    /** 周次列表分隔符；与默认集合取并集（扩展而非替换），默认值与原 `parseWeeks` 的分隔符逐字一致 */
    val weekSeparators: List<String> = DEFAULT_WEEK_SEPARATORS
) {
    companion object {
        /**
         * 这四个标签顺序就是 CellText 里原有正则的**字面量顺序**。
         * 顺序变了 `find` 的匹配起点会变，解析结果也可能变 —— golden 会直接失败。
         */
        val DEFAULT_ROOM_TAGS = listOf("场地", "教室", "地点", "上课地点", "上课教室")
        val DEFAULT_TEACHER_TAGS = listOf("教师", "老师", "任课教师", "授课教师")

        /**
         * 与旧 `parseWeeks` 的 `split(',', '，', '、', ';', '；')` **逐字等价**。
         */
        val DEFAULT_WEEK_SEPARATORS = listOf(",", "，", "、", ";", "；")

        /**
         * 与旧 CellText 的两个节次正则**逐字等价**：
         *  - 第 0 条 = `SECTION_RANGE`（可带括号/第、区间、可带「节」）
         *  - 第 1 条 = `SECTION_ONE`（必须带「第」、单节）
         *
         * 顺序即行为：先区间后单节，与旧 `sectionOf` 的两次 `find` 顺序一致。
         */
        val DEFAULT_SECTION_PATTERNS: List<String> = listOf(
            "[（(]?\\s*第?\\s*(\\d{1,2})\\s*[-~—–至]\\s*(\\d{1,2})\\s*节\\s*[)）]?",
            "[（(]?\\s*第\\s*(\\d{1,2})\\s*节\\s*[)）]?"
        )

        /**
         * 旧 `dayIndexOf` 认的全部写法（含单字、周/星期/礼拜前缀、周天）。
         *
         * 匹配用「整串相等」或「以别名结尾」，而所有别名的末字都在
         * `一 二 三 四 五 六 日 天` 之内 —— 所以对**任何**输入，
         * 用本表判定与旧实现「只看最后一个字」的结果完全一致。
         */
        val DEFAULT_DAY_ALIASES: Map<String, Int> = LinkedHashMap<String, Int>().apply {
            val single = listOf("一", "二", "三", "四", "五", "六", "日")
            single.forEachIndexed { i, c ->
                put("周$c", i + 1)
                put("星期$c", i + 1)
            }
            listOf("一", "二", "三", "四", "五", "六").forEachIndexed { i, c -> put("礼拜$c", i + 1) }
            put("礼拜天", 7)
            put("周天", 7)
            // 单字别名就是旧实现 when(last) 的那一支
            single.forEachIndexed { i, c -> put(c, i + 1) }
            put("天", 7)
        }

        /** 默认包 = 现有硬编码；改这里会让 23 份 golden 失败。 */
        val GENERAL = RulePack(id = "general", dayAliases = DEFAULT_DAY_ALIASES)
        val ZHENGFANG = RulePack(
            id = "zhengfang",
            name = "正方教务系统",
            headerHints = listOf("正方", "jwgl", "教务管理系统")
        )
        val QIANGZHI = RulePack(
            id = "qiangzhi",
            name = "强智教务系统",
            headerHints = listOf("强智", "qzd", "教务系统")
        )
    }
}

object RulePackRegistry {

    /** 内置包。检测顺序即优先级（GENERAL 永远兜底）。 */
    val BUILTIN: List<RulePack> = listOf(RulePack.ZHENGFANG, RulePack.QIANGZHI, RulePack.GENERAL)

    /** id 只允许字母开头，避免空串、纯符号这类无法落盘的标识。 */
    private val ID_PATTERN = Regex("[A-Za-z][A-Za-z0-9_.-]*")

    /**
     * 解析 JSON 规则包。
     *
     * 缺字段一律回落默认值（与历史上写死的标签/写法等价），
     * 但 **id 为空或非法返回 null** —— 调用方据此回落 [RulePack.GENERAL]。
     */
    fun fromJson(text: String): RulePack? {
        if (text.isBlank()) return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null

        val id = obj.optString("id", "").trim()
        if (!ID_PATTERN.matches(id)) return null

        return RulePack(
            id = id,
            name = obj.optString("name", "").trim().ifEmpty { id },
            headerHints = obj.readStringList("headerHints", emptyList()),
            dayAliases = obj.readDayAliases(),
            roomTags = obj.readStringList("roomTags", RulePack.DEFAULT_ROOM_TAGS),
            teacherTags = obj.readStringList("teacherTags", RulePack.DEFAULT_TEACHER_TAGS),
            sectionPatterns = obj.readStringList("sectionPatterns", RulePack.DEFAULT_SECTION_PATTERNS),
            weekSeparators = obj.readStringList("weekSeparators", RulePack.DEFAULT_WEEK_SEPARATORS)
        )
    }

    /**
     * 按 [RulePack.headerHints] 不区分大小写命中，返回第一个非 GENERAL 的包；
     * 未命中返回 [RulePack.GENERAL]。
     */
    fun detect(text: String, packs: List<RulePack> = BUILTIN): RulePack {
        if (text.isBlank()) return RulePack.GENERAL
        val lower = text.lowercase()
        return packs.firstOrNull { pack ->
            pack.id != RulePack.GENERAL.id &&
                pack.headerHints.any { hint -> hint.isNotBlank() && lower.contains(hint.lowercase()) }
        } ?: RulePack.GENERAL
    }

    private fun JSONObject.readStringList(key: String, fallback: List<String>): List<String> {
        val arr = optJSONArray(key) ?: return fallback
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) out += s
        }
        return out.ifEmpty { fallback }
    }

    private fun JSONObject.readDayAliases(): Map<String, Int> {
        val obj = optJSONObject("dayAliases") ?: return emptyMap()
        val out = LinkedHashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next().trim()
            val day = obj.optInt(key, -1)
            if (key.isNotEmpty() && day in 1..7) out[key] = day
        }
        return out
    }
}