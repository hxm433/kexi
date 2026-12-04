package com.kexi.timetable.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kexi.timetable.ui.components.ActionChip
import com.kexi.timetable.ui.components.SettingsCard
import com.kexi.timetable.ui.components.Stepper
import com.kexi.timetable.ui.components.clickableNoRipple
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.vm.AppState


@Composable
internal fun SemesterPage(state: AppState, actions: SemesterActions, glass: GlassStyle) {
    val sem = state.semester
    SettingsCard(glass, title = "当前学期", index = 0) {
        if (sem == null) {
            Text("还没有学期", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(
                "${sem.name} · 共 ${sem.totalWeeks} 周",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "开学日 ${java.time.LocalDate.ofEpochDay(sem.startEpochDay)}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionChip("前移一周") { actions.shiftSemesterStart(-7) }
                ActionChip("后移一周") { actions.shiftSemesterStart(7) }
            }

            // 多个学期时给一个切换入口 —— 数据层早就支持，之前 UI 一直没暴露
            if (state.semesters.size > 1) {
                Spacer(Modifier.height(12.dp))
                Text("切换学期", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                state.semesters.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.name,
                                fontSize = 13.sp,
                                color = if (item.id == sem.id) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "${item.totalWeeks} 周" + if (item.archived) " · 已归档" else "",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (item.id == sem.id) {
                            Text("当前", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        } else {
                            ActionChip("切换") { actions.switchSemester(item.id) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            ActionChip("把本周设为第 1 周") { actions.alignSemesterToThisWeek() }
        }
    }
    SettingsCard(glass, title = "周次校准", index = 1) {
        val weeks = sem?.totalWeeks ?: 20
        Stepper("总周数", weeks, "${weeks} 周") { actions.setTotalWeeks(it) }
    }
    SettingsCard(glass, title = "课表", index = 2) {
        state.timetables.forEach { t ->
            val active = t.id == state.timetable?.id
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else Color.Transparent
                    )
                    .clickableNoRipple { actions.switchTimetable(t.id) }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(t.name, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                if (active) Text("当前", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(4.dp))
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip("新建课表") { actions.createTimetable("新课表 ${state.timetables.size + 1}") }
            ActionChip("新建学期") { actions.createSemester(com.kexi.timetable.data.repo.KexiRepository.suggestSemesterName(), 20) }
        }
    }
}