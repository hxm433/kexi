package com.kexi.timetable.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.kexi.timetable.domain.model.CourseSlot
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.domain.time.WeekMask
import com.kexi.timetable.ui.components.ActionChip
import com.kexi.timetable.ui.components.clickableNoRipple
import com.kexi.timetable.ui.components.LevelSegmented
import com.kexi.timetable.ui.components.SectionLabel
import com.kexi.timetable.ui.components.Stepper
import com.kexi.timetable.ui.glass.BackdropImage
import com.kexi.timetable.ui.glass.EntranceItem
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import com.kexi.timetable.ui.vm.AppState
import com.kexi.timetable.domain.time.WeekDayNames

/** 编辑中的时段草稿：周次是自由文本，保存时才解析成掩码。 */
data class SlotDraft(
    val day: Int,
    val start: Int,
    val end: Int,
    val weeks: String,
    val teacher: String = "",
    val room: String = ""
)

/**
 * 去掉完全重复的时段草稿。
 *
 * 面板打开时会预置一个时段（`if (isEmpty()) add(...)`），用户若再点「+ 添加时段」，
 * 就会得到两条一模一样的草稿。不去重的话：课表同一位置叠两个色块、
 * 详情页同一个时段连着列两遍（实测确认过）。
 *
 * 判重键包含星期 / 起止节次 / 周次 / 教师覆盖 / 教室覆盖。
 * 教师或教室不同的**不算重复** —— 「同一节课分两段上、老师不同」是合法场景。
 *
 * 注意周次用原始字符串比较而不是解析后的 bitmask：解析失败的草稿
 * 会在调用方被 `mapNotNull` 丢掉，这里保持与用户输入一致即可。
 */
fun dedupeSlotDrafts(drafts: List<SlotDraft>): List<SlotDraft> = drafts.distinctBy {
    listOf(it.day, it.start, it.end, it.weeks, it.teacher.trim(), it.room.trim())
}

/**
 * 课程编辑底部抽屉。
 *
 * 一个课程可以挂多个时段，每个时段能单独覆盖教师/教室（「第 7 周换老师」就落在 override 上）。
 * 这里只负责收集输入，校验与冲突检测在 ViewModel / 领域层。
 */
@Composable
fun CourseEditorSheet(
    state: AppState,
    editing: CourseWithSlots?,
    /** 点空白格进来时带的落点：新建课程默认落在这一格 */
    presetDay: Int? = null,
    presetSection: Int? = null,
    glass: GlassStyle,
    /** 保存被拒时的原因（时间冲突等）：常驻显示在面板里，不只靠一闪而过的 toast */
    errorText: String? = null,
    onDismiss: () -> Unit,
    onSave: (Long, String, String, String, String, Int, Int, Float, List<CourseSlot>) -> Unit
) {
    BackHandler { onDismiss() }

    val haptics = rememberHaptics()

    // **每个 remember 都必须以「正在编辑的课程」为 key。**
    //
    // 原来全是无 key 的 `remember { mutableStateOf(...) }`：面板虽然写在
    // `if (editorOpen)` 里，但当「添加课程」与「编辑课程」在相近的帧里切换时，
    // Compose 会复用同一个 slot，state 沿用的是上一种模式的值。
    //
    // 实测（模拟器 R5 走查）：先「添加课程」输入 Math 保存，再点该课「编辑」——
    // 课名/教师/教室/备注/学分**全部为空**，而周次正确显示 1-16。
    // 此时点「保存」就把课名写成空串，属于静默数据破坏。
    //
    // key 用 `editing?.course?.id`：新课时为 null（也参与比较），编辑时为具体 id。
    val editingKey = editing?.course?.id
    var name by remember(editingKey) { mutableStateOf(editing?.course?.name ?: "") }
    var teacher by remember(editingKey) { mutableStateOf(editing?.course?.teacher ?: "") }
    var room by remember(editingKey) { mutableStateOf(editing?.course?.room ?: "") }
    var note by remember(editingKey) { mutableStateOf(editing?.course?.note ?: "") }
    var category by remember(editingKey) { mutableIntStateOf(editing?.course?.category ?: 0) }
    var colorArgb by remember(editingKey) { mutableIntStateOf(editing?.course?.colorArgb ?: 0) }
    var credit by remember(editingKey) { mutableStateOf(editing?.course?.credit?.toString() ?: "") }
    val slots = remember(editingKey) {
        mutableStateListOf<SlotDraft>().apply {
            editing?.slots?.forEach {
                add(
                    SlotDraft(
                        it.dayOfWeek, it.startSection, it.endSection, it.mask.display(),
                        it.teacherOverride.cleanOverride(), it.roomOverride.cleanOverride()
                    )
                )
            }
            if (isEmpty()) {
                val day = presetDay?.coerceIn(1, 7) ?: 1
                val start = presetSection ?: 1
                add(SlotDraft(day, start, start + 1, "1-16"))
            }
        }
    }
    // 一个时段都没解析出周次时提示，避免「点了保存什么都没发生」
    var hint by remember { mutableStateOf<String?>(null) }

    // 上滑入场：规范要求 Sheet 420ms `cubic-bezier(.2,.9,.2,1)`
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val enter = remember { Animatable(900f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        enter.animateTo(0f, tween(GlassMotion.SHEET_MS, easing = GlassMotion.Emphasized))
    }

    // imePadding：不加的话键盘弹出后「保存 / 取消」被整个盖住，只能先收键盘
    Box(Modifier.fillMaxSize().imePadding()) {
        // 先重绘壁纸挡住下层页面内容：否则 92% 高的抽屉会把"空 / 今天没有课"透上来，
        // 和设置页的处理不一致，也影响可读性
        BackdropImage()
        // 遮罩是**兄弟节点**：如果它是 Sheet 的父节点，内层就得再套一个 clickable 来吞点击，
        // 而那个 clickable 会把 down 事件吃掉，下拉关闭就永远触发不了。
        // 壁纸已经在上面重绘过，这里只保留一层极淡的点击层；
        // 原来 0.55 的纯黑遮罩就是用户说的「黑磨砂」。
        Box(
            Modifier
                .fillMaxSize()
                // 用户口径：玻璃浮层不压暗；只保留点击层用于关闭。
                .clickableNoRipple(onDismiss)
        )
        GlassPanel(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                // lambda 重载：enter 是动画状态，放置阶段才读取
                .offset { IntOffset(0, enter.value.roundToInt()) },
            style = glass.copy(cornerRadiusPx = 30f * 3)
        ) {
        Column(
            Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            // 内容区单独滚动：底部「取消 / 保存」固定在 Sheet 底边，
            // 否则键盘一弹出就把按钮顶到屏幕外（实测保存点不到）
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 20.dp, bottom = 8.dp)
            ) {
            Text(
                if (editing == null) "添加课程" else "编辑课程",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(name, { name = it }, label = { Text("课程名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(teacher, { teacher = it }, label = { Text("教师") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(room, { room = it }, label = { Text("教室") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(note, { note = it }, label = { Text("备注") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(
                    credit, { raw ->
                        val cleaned = raw.filter { ch -> ch.isDigit() || ch == '.' }
                        val firstDot = cleaned.indexOf('.')
                        credit = if (firstDot < 0) cleaned else cleaned.substring(0, firstDot + 1) +
                            cleaned.substring(firstDot + 1).replace(".", "")
                    },
                    label = { Text("学分") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.width(90.dp)
                )
            }

            Spacer(Modifier.height(12.dp))
            SectionLabel("类型")
            LevelSegmented(listOf("必修", "选修", "实验", "其他"), category, onSelect = { category = it })
            Spacer(Modifier.height(8.dp))
            CourseColorRow(colorArgb) { colorArgb = it }

            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionLabel("时段（可多个）")
                ActionChip("+ 添加时段") { slots.add(SlotDraft(1, 1, 2, "1-16")) }
            }

            slots.forEachIndexed { index, slot ->
                Spacer(Modifier.height(8.dp))
                // 加/删时段时高度平滑过渡，新时段自己淡入
                EntranceItem(0) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .animateContentSize(tween(GlassMotion.BASE_MS, easing = GlassMotion.Standard))
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f))
                        .padding(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LevelSegmented(
                            WeekDayNames.SINGLE.map { it.toString() },
                            slot.day - 1,
                            onSelect = { slots[index] = slot.copy(day = it + 1) }
                        )
                        Spacer(Modifier.width(8.dp))
                        if (slots.size > 1) {
                            ActionChip("删") { slots.removeAt(index) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Stepper("起", slot.start) { v ->
                            val start = v.coerceIn(1, 14)
                            slots[index] = slot.copy(start = start, end = maxOf(slot.end, start))
                        }
                        Stepper("止", slot.end) { v -> slots[index] = slot.copy(end = v.coerceIn(slot.start, state.sectionCount())) }
                    }
                    Spacer(Modifier.height(6.dp))
                    // 三档模式只把「模式 + 起止周」写成文本，保存仍走 WeekMask.parse；
                    // 不规则周次既不选中模式、也不改写用户原文
                    WeekParityPicker(slot.weeks) { slots[index] = slot.copy(weeks = it) }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        slot.weeks,
                        { slots[index] = slot.copy(weeks = it) },
                        label = { Text("周次") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    // 这一段的教师/教室可以不同：留空 = 跟随课程
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            slot.teacher,
                            { slots[index] = slot.copy(teacher = it) },
                            label = { Text("教师(本段)") },
                            placeholder = { Text(teacher.ifBlank { "同课程" }) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            slot.room,
                            { slots[index] = slot.copy(room = it) },
                            label = { Text("教室(本段)") },
                            placeholder = { Text(room.ifBlank { "同课程" }) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                }
            }

            hint?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }

            }
            // 冲突提示常驻：toast 一闪就没，用户往往来不及读完「和哪门课、哪一节冲突」
            if (!errorText.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        errorText,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .pressable { haptics.tick(); onDismiss() },
                    contentAlignment = Alignment.Center
                ) { Text("取消", style = MaterialTheme.typography.labelLarge) }

                Box(
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.62f),
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)
                            )
                        )
                    )
                        .pressable {
                            haptics.tick()
                            val id = editing?.course?.id ?: 0L
                            // **去重**：面板打开时已预置一个时段（`if (isEmpty()) add(...)`），
                            // 用户若再点「+ 添加时段」，会得到两条完全相同的草稿。
                            // 不去重的话：课表上同一位置叠两个色块、详情页同一个时段列两遍。
                            //
                            // 只对「星期 + 起止节次 + 周次」完全相同的去重；教师/教室覆盖不同
                            // 视为不同时段（同一节课分两段上、老师不同，是合法场景）。
                            val parsed = dedupeSlotDrafts(slots).mapNotNull { d ->
                                val mask = WeekMask.parse(d.weeks) ?: return@mapNotNull null
                                CourseSlot(
                                    id = 0, courseId = id, dayOfWeek = d.day,
                                    startSection = d.start, endSection = d.end, mask = mask,
                                    teacherOverride = d.teacher.trim().takeIf { it.isNotBlank() },
                                    roomOverride = d.room.trim().takeIf { it.isNotBlank() }
                                )
                            }.distinctBy {
                                listOf(
                                    it.dayOfWeek, it.startSection, it.endSection,
                                    it.mask.bits, it.teacherOverride, it.roomOverride
                                )
                            }
                            if (parsed.isEmpty()) {
                                hint = "周次解析不出来，写成 1-16 或 1-8,10-16 这种"
                            } else {
                                hint = null
                                onSave(id, name, teacher, room, note, category, colorArgb,
                                    credit.toFloatOrNull() ?: 0f, parsed)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("保存", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
        }
    }
}

/**

 * 老备份里没值的 override 字段被写成字面量 `"null"`（`JSONObject.optString` 的坑），
 * 恢复后输入框里就会显示 null。这里兜一道，用户不用手删。
 */
private fun String?.cleanOverride(): String =
    if (this == null || this == "null") "" else this
