package com.kexi.timetable.importer.parser

import java.time.format.DateTimeFormatter
import java.time.LocalDate
import java.time.LocalDateTime
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.DraftWarning
import com.kexi.timetable.importer.FieldScore
import com.kexi.timetable.importer.ParsedSchedule

/**
 * ICS 日历导入。
 *
 * **关键前提**：ICS 只有绝对时间，没有「第几节」。所以必须传入学校的节次时间表，
 * 把 `08:00-09:40` 反推成 `第 1-2 节`。没有节次表，ICS 导入就不成立。
 *
 * 支持 `FREQ=WEEKLY` / `INTERVAL` / `COUNT` / `UNTIL`。
 *
 * 重写说明（P2-c）：事件 → 草稿 的过程收成 [readEvent]，返回
 * 「接受」或「跳过 + 文案」，把四条跳过原因显式化；`RRULE` 展开与节次反推各自独立成函数。
 * **行为细节原样保留**：跳过警告的编号是 `事件序号`（从 1 开始，不是行号）；
 * `DTEND` 缺失时按 +90 分钟算；`UNTIL` 的边界比较用的是 `firstDate + n*interval 周`；
 * `EXDATE` 只会剔除整周（不是只剔那一天）。
 */
class IcsParser(
    private val semesterStart: LocalDate,
    private val totalWeeks: Int,
    private val scheme: SectionScheme,
    private val maxSection: Int = 15
) : TextParser {

    override fun canParse(content: String): Boolean =
        content.contains("BEGIN:VCALENDAR", ignoreCase = true) ||
            content.contains("BEGIN:VEVENT", ignoreCase = true)

    override fun parse(content: String): ParsedSchedule {
        val events = parseEvents(content)
        if (events.isEmpty()) {
            return ParsedSchedule(warnings = listOf(DraftWarning(0, "ics 文件里没有可用事件（需含 DTSTART 与 SUMMARY）")))
        }

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        events.forEachIndexed { i, event ->
            when (val result = readEvent(event, i + 1)) {
                is EventResult.Accepted -> drafts += result.draft
                is EventResult.Skipped -> warnings += DraftWarning(result.serial, result.reason)
            }
        }
        return ParsedSchedule(drafts, warnings)
    }

    // ---------------- 单个事件 ----------------

    private fun readEvent(event: Event, serial: Int): EventResult {
        val summary = event.summary.trim()
        if (summary.isEmpty()) return EventResult.Skipped(serial, "事件缺少 SUMMARY，已跳过")

        val start = event.start
            ?: return EventResult.Skipped(serial, "「$summary」缺少 DTSTART，已跳过")

        val end = event.end ?: start.plusMinutes(DEFAULT_MINUTES)
        val range = matchSections(start.minuteOfDay(), end.minuteOfDay())
            ?: return EventResult.Skipped(serial, "「$summary」时间不在任何节次区间内，已跳过")

        val weeks = expandWeeks(event, start.toLocalDate())
        if (weeks.isEmpty()) {
            return EventResult.Skipped(serial, "「$summary」换算不出学期周次，已跳过")
        }

        val teacher = teacherOf(event.description)
        val room = event.location.trim()

        // ICS 的 NAME / DAY / WEEKS 都是文件里的显式字段（SUMMARY / DTSTART / RRULE），
        // 由结构直接定位，给 structural；SECTIONS 是用节次时间表「反推」的，只能算启发式；
        // 教师/教室再按值本身的形态细化（描述里带 `教师:` 前缀的会升到显式标签）。
        val scores = LinkedHashMap<DraftField, FieldScore>()
        scores[DraftField.NAME] = GenericFieldScorer.structural()
        scores[DraftField.DAY] = GenericFieldScorer.structural()
        scores[DraftField.SECTIONS] = GenericFieldScorer.heuristic()
        scores[DraftField.WEEKS] = GenericFieldScorer.structural()
        if (teacher.isNotEmpty()) {
            scores[DraftField.TEACHER] = GenericFieldScorer.fromText(teacher, DraftField.TEACHER)
        }
        if (room.isNotEmpty()) {
            scores[DraftField.ROOM] = GenericFieldScorer.fromText(room, DraftField.ROOM)
        }

        return EventResult.Accepted(
            CourseDraft(
                name = summary,
                teacher = teacher,
                room = room,
                dayOfWeek = start.dayOfWeek.value,
                startSection = range.first,
                endSection = range.last,
                weeks = weeks,
                fieldScores = scores
            )
        )
    }

    /** 描述形如 `张伟·周一 1-2 节·1-16 周`：取第一个 `·` 前的人名，`周次…` 开头的不算人名。 */
    private fun teacherOf(description: String): String =
        description.substringBefore("·").trim()
            .takeIf { it.isNotEmpty() && !it.startsWith("周次") }
            .orEmpty()

    private fun LocalDateTime.minuteOfDay(): Int = hour * 60 + minute

    // ---------------- 事件块解析 ----------------

    private data class Event(
        val summary: String,
        val location: String,
        val description: String,
        val start: LocalDateTime?,
        val end: LocalDateTime?,
        val rrule: String?,
        val exdates: List<LocalDate>
    )

    private fun parseEvents(text: String): List<Event> {
        return VEVENT.findAll(text).map { block ->
            val body = block.groupValues[1]
            Event(
                summary = field(body, "SUMMARY").orEmpty(),
                location = field(body, "LOCATION").orEmpty(),
                description = field(body, "DESCRIPTION").orEmpty(),
                start = parseDateTime(field(body, "DTSTART")),
                end = parseDateTime(field(body, "DTEND")),
                rrule = field(body, "RRULE"),
                exdates = EXDATE.findAll(body)
                    .mapNotNull { parseDateTime(it.groupValues[1].trim())?.toLocalDate() }
                    .toList()
            )
        }.toList()
    }

    /** 取一行字段值：`NAME;参数:值`。逗号与换行按 ICS 规则反转义。 */
    private fun field(body: String, name: String): String? {
        val m = fieldRegex(name).find(body) ?: return null
        return m.groupValues[1].trim().replace("\\,", ",").replace("\\n", "\n")
    }

    /**
     * 按字段名取正则，**编译一次后复用**。
     *
     * 原来每次 `field()` 都现写 `Regex("^$name[^:]*:(.*)$")`：一个 30 事件的 ics
     * 要编译 150 次正则，而字段名只有固定的那几个。缓存后行为完全一致
     * （同一个 pattern、同一组 RegexOption），只是不再重复编译。
     */
    private fun fieldRegex(name: String): Regex = fieldCache.getOrPut(name) {
        Regex("^$name[^:]*:(.*)$", RegexOption.MULTILINE)
    }

    /** `20260907T080000Z` / `20260907T080000` / `20260907` 三种写法都能吃；解析不了返回 null。 */
    private fun parseDateTime(raw: String?): LocalDateTime? {
        if (raw == null) return null
        val v = raw.trim().removeSuffix("Z")
        return runCatching {
            when {
                v.contains('T') -> LocalDateTime.parse(v, DATE_TIME)
                v.length >= 8 -> LocalDate.parse(v.take(8), DATE_ONLY).atStartOfDay()
                else -> null
            }
        }.getOrNull()
    }

    // ---------------- 周次推算 ----------------

    /**
     * 展开 RRULE → 学期周次列表。
     *
     * 只处理「按周重复」：`INTERVAL` 步长、`COUNT` 次数、`UNTIL` 截止日。
     * `EXDATE` 的语义是**剔除整周**（那一天所在周都不排），因为课表按周表达。
     */
    private fun expandWeeks(event: Event, firstDate: LocalDate): List<Int> {
        val firstWeek = WeekMath.weekOf(firstDate, semesterStart.toEpochDay())
        val rrule = event.rrule
            ?: return if (firstWeek in 1..totalWeeks) listOf(firstWeek) else emptyList()

        val interval = INTERVAL_RE.find(rrule)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val count = COUNT_RE.find(rrule)?.groupValues?.get(1)?.toIntOrNull()
        val until = UNTIL_RE.find(rrule)?.groupValues?.get(1)
            ?.let { parseDateTime(it)?.toLocalDate() }

        val weeks = ArrayList<Int>()
        var week = firstWeek
        var occurrence = 0
        val limit = count ?: totalWeeks

        while (occurrence < limit && week <= totalWeeks) {
            if (week >= 1) weeks += week
            occurrence++
            week += interval
            if (until != null && firstDate.plusWeeks((occurrence * interval).toLong()) > until) break
        }

        val excludedWeeks = event.exdates.map { WeekMath.weekOf(it, semesterStart.toEpochDay()) }
        return weeks.distinct().filter { it !in excludedWeeks }
    }

    /**
     * 时间区间 → 节次范围（用学校节次表反推）。
     *
     * 起始时间落在哪一节就用哪一节；落在两节之间时取「还没结束的第一节」。
     * 跨越的节数按「有交集的节次个数」算，且不超过 [maxSection]。
     */
    private fun matchSections(startMinute: Int, endMinute: Int): IntRange? {
        val slots = scheme.effectiveSlots().filter { it.kind == 0 }
        if (slots.isEmpty()) return null

        val first = slots.firstOrNull { startMinute >= it.startMinute && startMinute < it.endMinute }
            ?: slots.firstOrNull { startMinute < it.endMinute }
            ?: return null

        val span = slots.count { it.startMinute < endMinute && it.endMinute > startMinute }
            .coerceAtLeast(1)
        val last = (first.idx + span - 1).coerceAtMost(maxSection)
        return first.idx..last
    }

    private sealed interface EventResult {
        class Accepted(val draft: CourseDraft) : EventResult
        /** [serial] 是事件序号（从 1 开始），不是文件行号。 */
        class Skipped(val serial: Int, val reason: String) : EventResult
    }

    private companion object {
        const val DEFAULT_MINUTES = 90L
        val VEVENT = Regex("BEGIN:VEVENT(.*?)END:VEVENT", RegexOption.DOT_MATCHES_ALL)
        val EXDATE = Regex("EXDATE[^:]*:(.+)")
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        val DATE_ONLY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")

        /** 字段名 → 已编译正则。字段名只有固定几个，跨实例共享即可。 */
        val fieldCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()

        /** RRULE 里的三个数值字段，同样只编译一次。 */
        val INTERVAL_RE = Regex("INTERVAL=(\\d+)")
        val COUNT_RE = Regex("COUNT=(\\d+)")
        val UNTIL_RE = Regex("UNTIL=([0-9T]+)")
    }
}
