package com.kexi.timetable.importer

import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.importer.parser.TextParser
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/*
 * 【测试专用 · 对照实现】原文逐字复制自
 *   app/src/main/java/com/kexi/timetable/importer/parser/IcsParser.kt
 * 仅把类名改为 LegacyIcsParser，逻辑一字未改。不得修改。
 */

class LegacyIcsParser(
    private val semesterStart: LocalDate,
    private val totalWeeks: Int,
    private val scheme: SectionScheme,
    private val maxSection: Int = 15
) : TextParser {

    override fun canParse(content: String): Boolean =
        content.contains("BEGIN:VCALENDAR", ignoreCase = true) || content.contains("BEGIN:VEVENT", ignoreCase = true)

    override fun parse(content: String): ParsedSchedule {
        val events = parseEvents(content)
        if (events.isEmpty()) {
            return ParsedSchedule(warnings = listOf(DraftWarning(0, "ics 文件里没有可用事件（需含 DTSTART 与 SUMMARY）")))
        }

        val drafts = ArrayList<CourseDraft>()
        val warnings = ArrayList<DraftWarning>()

        events.forEachIndexed { i, ev ->
            val summary = ev.summary.trim()
            if (summary.isEmpty()) {
                warnings += DraftWarning(i + 1, "事件缺少 SUMMARY，已跳过")
                return@forEachIndexed
            }
            val start = ev.start
            if (start == null) {
                warnings += DraftWarning(i + 1, "「$summary」缺少 DTSTART，已跳过")
                return@forEachIndexed
            }
            val end = ev.end ?: start.plusMinutes(90)

            val range = matchSections(start.toLocalTime().let { it.hour * 60 + it.minute },
                end.toLocalTime().let { it.hour * 60 + it.minute })
            if (range == null) {
                warnings += DraftWarning(i + 1, "「$summary」时间不在任何节次区间内，已跳过")
                return@forEachIndexed
            }

            val weeks = expandWeeks(ev, start.toLocalDate())
            if (weeks.isEmpty()) {
                warnings += DraftWarning(i + 1, "「$summary」换算不出学期周次，已跳过")
                return@forEachIndexed
            }

            drafts += CourseDraft(
                name = summary,
                teacher = ev.description.substringBefore("·").trim().takeIf {
                    it.isNotEmpty() && !it.startsWith("周次")
                }.orEmpty(),
                room = ev.location.trim(),
                dayOfWeek = start.dayOfWeek.value,
                startSection = range.first,
                endSection = range.last,
                weeks = weeks
            )
        }
        return ParsedSchedule(drafts, warnings)
    }

    // ---------------- 内部 ----------------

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
        val out = ArrayList<Event>()
        val blocks = Regex("BEGIN:VEVENT(.*?)END:VEVENT", RegexOption.DOT_MATCHES_ALL).findAll(text)
        for (b in blocks) {
            val body = b.groupValues[1]
            out += Event(
                summary = field(body, "SUMMARY").orEmpty(),
                location = field(body, "LOCATION").orEmpty(),
                description = field(body, "DESCRIPTION").orEmpty(),
                start = parseDateTime(field(body, "DTSTART")),
                end = parseDateTime(field(body, "DTEND")),
                rrule = field(body, "RRULE"),
                exdates = Regex("EXDATE[^:]*:(.+)").findAll(body)
                    .mapNotNull { parseDateTime(it.groupValues[1].trim())?.toLocalDate() }
                    .toList()
            )
        }
        return out
    }

    private fun field(body: String, name: String): String? {
        val m = Regex("^$name[^:]*:(.*)$", RegexOption.MULTILINE).find(body) ?: return null
        return m.groupValues[1].trim().replace("\\,", ",").replace("\\n", "\n")
    }

    private fun parseDateTime(raw: String?): LocalDateTime? {
        if (raw == null) return null
        val v = raw.trim().removeSuffix("Z")
        return runCatching {
            when {
                v.contains('T') -> LocalDateTime.parse(v, DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
                v.length >= 8 -> LocalDate.parse(v.take(8), DateTimeFormatter.ofPattern("yyyyMMdd")).atStartOfDay()
                else -> null
            }
        }.getOrNull()
    }

    /** 展开 RRULE 得到学期周次列表。 */
    private fun expandWeeks(ev: Event, firstDate: LocalDate): List<Int> {
        val firstWeek = WeekMath.weekOf(firstDate, semesterStart.toEpochDay())
        val rrule = ev.rrule

        if (rrule == null) {
            return if (firstWeek in 1..totalWeeks) listOf(firstWeek) else emptyList()
        }
        val interval = Regex("INTERVAL=(\\d+)").find(rrule)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val count = Regex("COUNT=(\\d+)").find(rrule)?.groupValues?.get(1)?.toIntOrNull()
        val until = Regex("UNTIL=([0-9T]+)").find(rrule)?.groupValues?.get(1)
            ?.let { parseDateTime(it)?.toLocalDate() }

        val out = ArrayList<Int>()
        var week = firstWeek
        var n = 0
        val limit = count ?: totalWeeks
        while (n < limit && week <= totalWeeks) {
            if (week >= 1) out += week
            n++
            week += interval
            if (until != null && firstDate.plusWeeks((n * interval).toLong()) > until) break
        }
        return out.distinct().filter { it !in ev.exdates.map { d -> WeekMath.weekOf(d, semesterStart.toEpochDay()) } }
    }

    /** 时间区间 → 节次范围（用学校节次表反推）。 */
    private fun matchSections(startMinute: Int, endMinute: Int): IntRange? {
        val slots = scheme.effectiveSlots().filter { it.kind == 0 }
        if (slots.isEmpty()) return null
        val first = slots.firstOrNull { startMinute >= it.startMinute && startMinute < it.endMinute }
            ?: slots.firstOrNull { startMinute < it.endMinute } ?: return null
        val span = slots.count { it.startMinute < endMinute && it.endMinute > startMinute }.coerceAtLeast(1)
        val last = (first.idx + span - 1).coerceAtMost(maxSection)
        return first.idx..last
    }
}
