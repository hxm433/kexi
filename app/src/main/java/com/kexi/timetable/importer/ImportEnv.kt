package com.kexi.timetable.importer

import com.kexi.timetable.data.repo.KexiRepository
import com.kexi.timetable.domain.model.SectionScheme
import java.time.LocalDate

/**
 * 一次解析所需的课表上下文快照。
 *
 * 从 [ImportRepository] 里提出来放到共享位置：格式路由不关心它，
 * 但「文字块 → 草稿」「草稿 → 校验」两类逻辑都要同一份参数。
 */
internal data class Env(
    val totalWeeks: Int,
    val maxSection: Int,
    val scheme: SectionScheme,
    val semesterStart: LocalDate,
    val dictionary: List<String>
)

/**
 * 每次解析都重新读取当前学期/课表/节次/词典，不缓存。
 *
 * 旧实现把 Env 缓存在实例里，只在 confirm/cancel 时清空；用户在设置里切换课表后
 * 若没走 cancel，下一次导入会用旧课表的节次方案和词典解析，结果错位。
 * 这几步都是 Room 查询，代价可忽略，正确性优先。
 */
internal suspend fun KexiRepository.loadEnv(): Env {
    ensureSeeded()
    val semester = currentSemester()
        ?: error("还没有学期，请先在设置里新建学期")
    val timetable = currentTimetable(semester.id)
        ?: error("还没有课表")
    val scheme = schemeFor(timetable)
    val maxSection = scheme.effectiveSlots()
        .filter { it.kind == 0 }
        .maxOfOrNull { it.idx } ?: 15
    val dictionary = coursesOf(timetable.id).map { it.course.name }.filter { it.length >= 2 }
    return Env(
        totalWeeks = semester.totalWeeks.coerceIn(1, 63),
        maxSection = maxSection.coerceIn(4, 20),
        scheme = scheme,
        semesterStart = LocalDate.ofEpochDay(semester.startEpochDay),
        dictionary = dictionary
    )
}