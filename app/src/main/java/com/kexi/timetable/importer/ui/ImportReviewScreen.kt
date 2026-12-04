package com.kexi.timetable.importer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kexi.timetable.importer.Confidence
import com.kexi.timetable.importer.CourseDraft
import com.kexi.timetable.importer.DraftField
import com.kexi.timetable.importer.DraftScoring
import com.kexi.timetable.importer.FieldSource
import com.kexi.timetable.importer.ImportUiState
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.ui.theme.contrastOn
import java.util.Locale

private val GREEN = Color(0xFF5FBF7A)
private val YELLOW = Color(0xFFE0B252)
private val RED = Color(0xFFE06C6C)



/** 字段中文名，给校对页直接用 */
private fun fieldLabel(f: DraftField): String = when (f) {
    DraftField.NAME -> "课程名"
    DraftField.TEACHER -> "教师"
    DraftField.ROOM -> "教室"
    DraftField.DAY -> "星期"
    DraftField.SECTIONS -> "节次"
    DraftField.WEEKS -> "周次"
}

/** 字段分来源的短标签：「规则」比「RULE_TAG」更能让用户理解为什么这条要复核。 */
private fun sourceLabel(s: FieldSource): String = when (s) {
    FieldSource.RULE_TAG -> "规则"
    FieldSource.HEURISTIC -> "启发"
    FieldSource.INFERRED -> "推断"
    FieldSource.OCR -> "识别"
}

/** 待确认字段的固定展示顺序：课程名 → 教师 → 教室 → 星期 → 节次 → 周次。 */
private val FIELD_DISPLAY_ORDER = listOf(
    DraftField.NAME,
    DraftField.TEACHER,
    DraftField.ROOM,
    DraftField.DAY,
    DraftField.SECTIONS,
    DraftField.WEEKS
)

/**
 * 校对页 —— 整个导入流程的关键交互。
 *
 * 设计原则只有一条：**宁可少导，不可错导**。
 * 绿条默认勾选，黄条/红条默认不勾，用户核对后自己勾。
 */
@Composable
fun ImportReviewScreen(
    state: ImportUiState,
    glass: GlassStyle,
    onToggle: (Int) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onToggleDoubts: () -> Unit,
    onSkipConflicts: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val schedule = state.schedule ?: return
    val haptics = rememberHaptics()
    val visible = state.visibleIndices()

    BackHandler { onCancel() }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // ── 标题 ──
                Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "校对确认",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "（${state.selectedCourseCount} 门课 · ${state.totalCount} 个时段，已选 ${state.selectedCount} 个）",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        buildString {
                            append(state.sourceLabel.ifBlank { "导入" })
                            if (state.doubtCount > 0) {
                                append(" · ${state.doubtCount} 个时段存疑（黄条，默认未选）：请核对后自行勾选")
                            } else {
                                append(" · 全部解析明确")
                            }
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 首条警告（带行号），照「下一节」的写法直接点名
                    schedule.warnings.firstOrNull()?.let { w ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "⚠ $w",
                            fontSize = 11.sp,
                            color = YELLOW
                        )
                    }
                    if (state.conflictCount > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "⚠ ${state.conflictCount} 个时段与现有课表或本批其他条目冲突，确认导入会被拦下",
                            fontSize = 11.sp,
                            color = RED
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniChip("全选") { haptics.tick(); onSelectAll(true) }
                        MiniChip("全不选") { haptics.tick(); onSelectAll(false) }
                        MiniChip(if (state.doubtsOnly) "看全部" else "只看存疑") {
                            haptics.tick(); onToggleDoubts()
                        }
                        if (state.conflictCount > 0) {
                            MiniChip("跳过冲突") { haptics.tick(); onSkipConflicts() }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // ── 条目列表 ──
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(visible, key = { it }) { index ->
                        DraftRow(
                            index = index,
                            draft = schedule.drafts[index],
                            conflict = state.conflictText(index),
                            onToggle = { haptics.tick(); onToggle(index) }
                        )
                    }
                }

                // ── 冲突提示（常驻）──
                // 导入被拦下时（与已有课表冲突），这里必须一直显示原因：
                // toast 一闪就没，用户根本来不及读完「和哪门课、哪个时段冲突」。
                if (!state.error.isNullOrBlank()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            state.error,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                // ── 底部按钮 ──
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ReviewButton("取消", false, Modifier.weight(1f)) { haptics.tick(); onCancel() }
                    ReviewButton(
                        if (state.selectedCount > 0) "确认导入 ${state.selectedCourseCount} 门课" else "确认导入",
                        true,
                        Modifier.weight(1.4f)
                    ) { haptics.tick(); onConfirm() }
                }
            }
        }
    }
}

@Composable
private fun DraftRow(
    index: Int,
    draft: CourseDraft,
    conflict: String?,
    onToggle: () -> Unit
) {
    val color = when (draft.confidence) {
        Confidence.GREEN -> GREEN
        Confidence.YELLOW -> YELLOW
        Confidence.RED -> RED
    }
    GlassPanel(
        modifier = Modifier.fillMaxWidth(),
        style = GlassStyle(
            enabled = true,
            cornerRadiusPx = 40f,
            blurRadiusPx = 12f,
            refractionHeightPx = 0f,
            refractionAmount = 0f,
            readability = 0.35f
        )
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressable(onToggle)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                Modifier
                    .padding(top = 5.dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    draft.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    draft.slotText,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (draft.teacher.isNotBlank() || draft.room.isNotBlank()) {
                    Text(
                        listOf(draft.teacher, draft.room).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
                draft.issues.forEach { issue ->
                    Text(
                        "· $issue",
                        fontSize = 11.sp,
                        color = if (draft.confidence == Confidence.RED) RED else YELLOW
                    )
                }
                // 字段级置信度：低于[DraftScoring.YELLOW_LINE]的字段
                // 单独点名并带上分数与来源，比整条黄条更精确 —— 用户知道要核的是教室还是节次，
                // 以及这个值是「规则命中」「启发式」还是「推断」来的。
                val lowFields = FIELD_DISPLAY_ORDER.mapNotNull { field ->
                    draft.fieldScores[field]
                        ?.takeIf { it.score < DraftScoring.YELLOW_LINE }
                        ?.let { field to it }
                }
                if (lowFields.isNotEmpty()) {
                    Text(
                        "待确认：" + lowFields.joinToString(" / ") { (field, score) ->
                            "${fieldLabel(field)}(${String.format(Locale.ROOT, "%.2f", score.score)} ${sourceLabel(score.source)})"
                        },
                        fontSize = 11.sp,
                        color = YELLOW
                    )
                }
                if (conflict != null) {
                    Text(
                        "⚠ $conflict",
                        fontSize = 11.sp,
                        color = RED
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .padding(top = 2.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(
                        if (draft.selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (draft.selected) "✓" else "",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    }
}

@Composable
private fun MiniChip(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f))
            .pressable(onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text, fontSize = 12.sp, color = contrastOn(MaterialTheme.colorScheme.surfaceContainerHigh))
    }
}

@Composable
private fun ReviewButton(text: String, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(
                if (primary) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
            )
            .pressable(onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
        )
    }
}
