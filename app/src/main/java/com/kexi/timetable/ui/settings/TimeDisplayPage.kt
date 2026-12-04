package com.kexi.timetable.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kexi.timetable.data.prefs.Settings
import com.kexi.timetable.domain.model.SectionSlot
import com.kexi.timetable.domain.time.WeekMath
import com.kexi.timetable.ui.components.ActionChip
import com.kexi.timetable.ui.components.SegmentRow
import com.kexi.timetable.ui.components.SettingsCard
import com.kexi.timetable.ui.components.SlotTimeRow
import com.kexi.timetable.ui.components.SwitchRow
import com.kexi.timetable.ui.components.TimeSettingRow
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.vm.AppState


@Composable
internal fun TimeDisplayPage(
    state: AppState,
    actions: TimeActions,
    s: Settings,
    glass: GlassStyle,
    onEditSlot: (SectionSlot) -> Unit,
    onPickDuration: () -> Unit,
    onPickBreak: () -> Unit
) {
    val scheme = state.scheme

    // 正在编辑「哪一段的起始时刻」：0=上午 1=下午 2=晚上，null=未打开
    var pickGroupStart by remember { mutableStateOf<Int?>(null) }

    val durationItems = remember { (5..180 step 5).map { "$it 分钟" } }
    val breakItems = remember { (0..120 step 5).map { "$it 分钟" } }

    SettingsCard(glass, title = "节次时间", index = 0) {
        if (scheme == null) {
            Text("还没有节次方案", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            TimeSettingRow("单节课程时长", "${scheme.sectionMinutes} 分钟") { onPickDuration() }
            TimeSettingRow("课间休息时长", "${scheme.breakMinutes} 分钟") { onPickBreak() }
            // ── 三段各自的起始时刻 ──
            //
            // 这是**默认值**，随时可改：上午、下午、晚上各自从哪一刻开始，
            // 只平移该段，不牵动另外两段。改完立刻重算该段每一节的时间。
            TimeSettingRow(
                "上午开始",
                WeekMath.formatMinute(s.morningStartMinute)
            ) { pickGroupStart = 0 }
            TimeSettingRow(
                "下午开始",
                WeekMath.formatMinute(s.afternoonStartMinute)
            ) { pickGroupStart = 1 }
            TimeSettingRow(
                "晚上开始",
                WeekMath.formatMinute(s.eveningStartMinute)
            ) { pickGroupStart = 2 }
        }
    }

    if (scheme != null) {
        // 上午 / 下午 / 晚上：按「明确的节数」分组（存在设置里），不按钟点切
        val allSections = scheme.effectiveSlots().count { it.kind == SectionSlot.KIND_SECTION }
        val mCount = s.morningCount.coerceIn(0, allSections)
        val aCount = s.afternoonCount.coerceIn(0, allSections - mCount)
        listOf("上午" to 0, "下午" to 1, "晚上" to 2).forEachIndexed { i, (name, group) ->
            // 只列课节。BREAK（历史遗留的午休记录）不占一行 ——
            // 上午/下午/晚上之间什么都不显示，与用户要求一致。
            // 迁移逻辑（repo.repairLegacySchemes）会把这些 BREAK 从库里清掉，
            // 这里过滤是为了「迁移尚未跑到」的那一瞬间也不闪出一行午休。
            val list = scheme.slotsOfGroup(group, mCount, aCount)
                .filter { it.kind == SectionSlot.KIND_SECTION }
            // BREAK（午休）也在这份列表里渲染，但「上午 4 节」这类计数只能算课节，
            // 否则插入午休后数字会从 4 跳到 5，点和减按钮都会错位。
            val sectionCount = list.count { it.kind == SectionSlot.KIND_SECTION }
            SettingsCard(glass, index = i + 1) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${name}课程节数",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    RoundCountButton("−") {
                        // 只有当方案**真的减少了**才同步更新分组边界。
                        // 原来是无条件 setXxxCount(mCount - 1)：当 withGroupCount 因边界
                        // （组内已为 0 / 总数已达上限）返回 this 时，设置被改了而方案没变 ——
                        // 上午/下午的分组边界与真实节数脱节，界面数字变了但课表没动。
                        val next = scheme.withGroupCount(mCount, aCount, group, sectionCount - 1)
                        if (next !== scheme) {
                            actions.saveScheme(next)
                            when (group) {
                                0 -> actions.setMorningCount(mCount - 1)
                                1 -> actions.setAfternoonCount(aCount - 1)
                            }
                        }
                    }
                    Text(
                        "$sectionCount",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.width(38.dp),
                        textAlign = TextAlign.Center
                    )
                    RoundCountButton("+") {
                        val next = scheme.withGroupCount(mCount, aCount, group, sectionCount + 1)
                        if (next !== scheme) {
                            actions.saveScheme(next)
                            when (group) {
                                0 -> actions.setMorningCount(mCount + 1)
                                1 -> actions.setAfternoonCount(aCount + 1)
                            }
                        }
                    }
                }
                list.forEach { sl ->
                    SlotTimeRow(
                        label = if (sl.kind == SectionSlot.KIND_SECTION) {
                            "第 ${sl.idx} 节课"
                        } else {
                            // 午休/晚自习这类自定义时段显示自己的名字，而不是「第 N 节课」
                            sl.label.ifBlank { "自定义时段" }
                        },
                        startMinute = sl.startMinute,
                        endMinute = sl.endMinute
                    ) { onEditSlot(sl) }
                }
                if (list.isEmpty()) {
                    Text(
                        "这一时段没有课",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
                    )
                }
            }
        }

        SettingsCard(glass, title = "更多", index = 4) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 「插入午休时段」已移除。
                //
                // 午休不再是一个可插入的「时段对象」：上午 8 点、下午 2 点、晚上 7 点
                // 各自独立起排，组与组之间天然空着，中间既没有格子也没有任何记录。
                // 用户明确要求「不需要添加午休的功能」。
                ActionChip("恢复默认时间") {
                    // 按当前各段节数重置为 8:00 / 14:00 / 19:00 三段起排
                    actions.restoreGroupedScheme()
                }
            }
        }
    }

    // 深浅色 / 动态配色已移到「个性化 → 主题」，这里不再重复
    SettingsCard(glass, title = "显示项", index = 6) {
        SegmentRow(
            "格高", listOf("紧凑", "标准", "宽松"),
            when (s.cellHeight) { 56 -> 0; 76 -> 2; else -> 1 }
        ) { actions.setCellHeight(listOf(56, 64, 76)[it]) }
        SegmentRow(
            "圆角", listOf("小", "标准", "大"),
            when { s.cornerRadius <= 12 -> 0; s.cornerRadius >= 20 -> 2; else -> 1 }
        ) { actions.setCornerRadius(listOf(10, 16, 22)[it]) }
        SwitchRow("显示教师", s.showTeacher) { actions.setShowTeacher(it) }
        SwitchRow("显示教室", s.showRoom) { actions.setShowRoom(it) }
        SwitchRow("显示周次", s.showWeeks) { actions.setShowWeeks(it) }
        SwitchRow("显示非本周课程", s.showOtherWeekCourse) { actions.setShowOtherWeek(it) }
    }

    // 三段起始时刻选择器。复用免打扰那套单时刻滚轮，只是标题和落点不同。
    pickGroupStart?.let { g ->
        val title = when (g) {
            0 -> "上午开始时间"
            1 -> "下午开始时间"
            else -> "晚上开始时间"
        }
        val current = when (g) {
            0 -> s.morningStartMinute
            1 -> s.afternoonStartMinute
            else -> s.eveningStartMinute
        }
        QuietMinuteSheet(
            title = title,
            current = current,
            glass = glass,
            onDismiss = { pickGroupStart = null },
            onConfirm = { m ->
                pickGroupStart = null
                actions.setGroupStart(g, m)
            }
        )
    }
}