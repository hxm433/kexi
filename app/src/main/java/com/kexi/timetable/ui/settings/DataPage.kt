package com.kexi.timetable.ui.settings

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.kexi.timetable.core.catchingCancellable
import com.kexi.timetable.core.log.Diag
import com.kexi.timetable.core.log.DiagLog
import com.kexi.timetable.ui.ScheduleImageExport
import com.kexi.timetable.ui.components.ActionChip
import com.kexi.timetable.ui.components.SegmentRow
import com.kexi.timetable.ui.components.SettingsCard
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.vm.AppState

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DataPage(state: AppState, actions: DataActions, glass: GlassStyle) {
    val files = rememberFileActions(actions, state.semester?.name ?: "课表")
    val batches by actions.importBatches.collectAsState()
    var restoreConfirm by remember { mutableStateOf(false) }
    val ctx = LocalContext.current

    // ── 日志与建议 ──
    // 建议文本只在本次界面存活期间保留：日志本身不留历史，这里的草稿也不该落盘。
    var diagNote by remember { mutableStateOf("") }
    var diagBusy by remember { mutableStateOf(false) }
    // 导出前预览：先让用户看清「里面到底有什么」，确认没有隐私再发出去
    var diagPreview by remember { mutableStateOf<String?>(null) }
    // 预览里被用户取消勾选、不想带出去的事件时间戳
    var diagDropped by remember { mutableStateOf(emptySet<Long>()) }
    // 打开预览时的事件快照（只用来列清单，文本仍按实时勾选重算）
    var diagEvents by remember { mutableStateOf(emptyList<DiagLog.Entry>()) }
    // 上次进程是否崩溃过。崩溃时缓冲已落盘，这里只负责提醒用户导出。
    val pendingCrash = remember { Diag.hadCrash() }

    // 设置里的档位同步到日志器。
    // Application 启动时只能先按默认档跑（DataStore 的 Flow 还没首帧），
    // 真正档位在这里读到后补一次 —— 否则用户改了档位、重进应用又变回标准。
    LaunchedEffect(state.settings.diagVerbosity) {
        Diag.setVerbosity(DiagLog.Verbosity.of(state.settings.diagVerbosity))
    }

    // 导出长图：直接在按钮的协程里做，不要用「置 flag → LaunchedEffect 里再置回」那套 ——
    // 那样 key 一变协程就被取消了，withContext 一挂起就整段没了（实测点了没反应）。
    val exportScope = rememberCoroutineScope()
    val doExportImage = {
        exportScope.launch {
            val scheme = state.scheme
            val sem = state.semester
            if (scheme == null || sem == null) {
                actions.toast("✗ 还没有课表，导不出图片")
            } else {
                val week = state.currentWeek().coerceAtLeast(1)
                // render 也要包住：它按课表行数分配一张大 Bitmap（ARGB_8888），
                // 低端机上可能 OutOfMemoryError；而 exportScope 是 rememberCoroutineScope，
                // 未捕获异常同样会让应用闪退。原实现只包了 save + 分享，render 是裸的。
                val rendered = catchingCancellable {
                    withContext(Dispatchers.Default) {
                        ScheduleImageExport.render(
                            title = sem.name,
                            subtitle = "第 $week 周 · 共 ${sem.totalWeeks} 周",
                            week = week,
                            scheme = scheme,
                            courses = state.courses,
                            dark = state.settings.themeMode == 2
                        )
                    }
                }
                val bitmap = rendered.getOrElse {
                    actions.toast("✗ 导出失败：${it.message ?: "生成图片时出错"}")
                    return@launch
                }
                runCatching {
                    val file = ScheduleImageExport.save(ctx, bitmap)
                    bitmap.recycle()
                    val uri = FileProvider.getUriForFile(
                        ctx, "${ctx.packageName}.fileprovider", file
                    )
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    ctx.startActivity(Intent.createChooser(send, "分享课表"))
                }.onFailure { actions.toast("✗ 导出失败：${it.message}") }
            }
        }
        Unit
    }

    SettingsCard(glass, title = "导入", index = 0) {
        Text(
            "截图 / PDF / Word / HTML / CSV / ics / 分享文本都能导；解析完先进校对页，确认后才写入课表。",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        ActionChip("选择文件导入") { files.import() }
    }

    SettingsCard(glass, title = "导入历史", index = 1) {
        if (batches.isEmpty()) {
            Text(
                "还没有导入记录。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
            batches.take(8).forEach { b ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${com.kexi.timetable.importer.sourceLabelOf(b.source)} · ${b.courseCount} 门",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            fmt.format(Date(b.createdAt)),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ActionChip("撤销") { actions.undoBatch(b.id) }
                }
            }
        }
    }
    SettingsCard(glass, title = "导出与恢复", index = 2) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip("导出 ICS") { files.exportIcs() }
            ActionChip("导出 CSV") { files.exportCsv() }
            ActionChip("备份 JSON") { files.backup() }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip("导出课表图片") { doExportImage() }
            ActionChip("从备份恢复") { restoreConfirm = true }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "备份是整库的（学期 / 课表 / 节次 / 课程），恢复会覆盖当前数据。",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    SettingsCard(glass, title = "日志与建议", index = 3) {
        Text(
            "遇到闪退、报错或哪里不对劲时，把当时的情况写在下面，再点导出。" +
                "导出的文件包含最近的操作记录与手机环境，方便定位问题。",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = diagNote,
            onValueChange = { if (it.length <= 2000) diagNote = it },
            label = { Text("你的建议或问题描述（可留空）") },
            placeholder = { Text("例如：导入课表后第 3 节课不见了") },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
            supportingText = {
                Text("${diagNote.length}/2000", fontSize = 11.sp)
            }
        )
        Spacer(Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // 先预览再导出：用户能亲眼确认「里面没有我的隐私」再发出去。
            // 直接拉分享面板的话，文件里有什么他完全不知道。
            ActionChip(if (diagBusy) "准备中…" else "预览并导出") {
                if (diagBusy) return@ActionChip
                diagBusy = true
                exportScope.launch {
                    catchingCancellable {
                        diagPreview = withContext(Dispatchers.IO) {
                            Diag.buildExportText(diagNote.trim())
                        }
                        diagDropped = emptySet()
                        diagEvents = DiagLog.snapshot()
                    }.onFailure { actions.toast("✗ 生成失败：${it.message ?: "未知错误"}") }
                        .also { diagBusy = false }
                }
                Unit
            }
            ActionChip("清空记录") {
                DiagLog.clear()
                Diag.clearCrash()
                actions.toast("✓ 已清空本次会话的记录")
            }
        }

        if (pendingCrash) {
            Spacer(Modifier.height(8.dp))
            Text(
                "⚠ 上次运行发生过闪退，崩溃信息已记录。现在导出即可把崩溃现场一并带走。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.error
            )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            "记录详细程度",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        SegmentRow(
            "详细程度",
            listOf("精简", "标准", "详细"),
            state.settings.diagVerbosity.coerceIn(0, 2)
        ) { actions.setDiagVerbosity(it) }
        Text(
            when (state.settings.diagVerbosity) {
                0 -> "精简：只记错误与崩溃，最多 100 条。"
                2 -> "详细：记录全部节点，最多 800 条。复现难的问题选这个。"
                else -> "标准：记录关键节点与错误，最多 300 条。"
            },
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(6.dp))
        Text(
            "日志只在内存里保留最近 ${DiagLog.capacity()} 条事件，不随时写盘；" +
                "只有你点导出、切到后台、或应用闪退时才生成文件。" +
                "内容不含账号、位置、通讯录；邮箱、手机号、证件号、文件路径等在写入前已自动抹除。",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    // 预览对话框：显示即将导出的完整文本，确认后才真的拉分享面板
    diagPreview?.let { _ ->
        AlertDialog(
            onDismissRequest = { diagPreview = null },
            title = { Text("导出前确认") },
            text = {
                Column {
                    Text(
                        "下面是即将导出的全部内容。有不想带出去的事件，可以在上方取消勾选；" +
                            "确认后点「分享」。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))

                    // 可剔除的事件列表。
                    // 为什么要这个：脱敏已抹掉手机号、证件号这类「格式化的隐私」，
                    // 但课程名、教师名是用户自己写的内容，会被保留 ——
                    // 他可能不想把「高等数学 张老师」这类信息发出去。逐条取消即可。
                    if (diagEvents.isNotEmpty()) {
                        Text(
                            "包含 ${diagEvents.size} 条事件（取消勾选可剔除）",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 140.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Column {
                                diagEvents.forEach { e ->
                                    val kept = e.at !in diagDropped
                                    // 整行可点，而不是只有 Checkbox 可点 ——
                                    // 实测：只有勾选框能点时，用户点文字没反应会以为功能坏了。
                                    fun toggle() {
                                        diagDropped = if (kept) diagDropped + e.at
                                        else diagDropped - e.at
                                    }
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .pressable { toggle() }
                                            .padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = kept,
                                            // Checkbox 自己也会收到点击；直接调 toggle 会翻两次，
                                            // 所以这里置 null 让点击穿透到整行。
                                            onCheckedChange = null
                                        )
                                        Text(
                                            "${e.level.name} ${e.tag}: ${e.message}",
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (kept) MaterialTheme.colorScheme.onSurface
                                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    Text(
                        "即将导出的内容预览",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            // 用当前勾选状态实时重算，而不是拿打开时的快照 ——
                            // 否则取消勾选后预览不变，用户会以为没生效。
                            Diag.buildExportText(diagNote.trim(), diagDropped),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    diagPreview = null
                    diagBusy = true
                    exportScope.launch {
                        catchingCancellable {
                            val file = withContext(Dispatchers.IO) {
                                val text = Diag.buildExportText(diagNote.trim(), diagDropped)
                                Diag.writeExport(text)
                            } ?: error("写文件失败")
                            val uri = FileProvider.getUriForFile(
                                ctx, "${ctx.packageName}.fileprovider", file
                            )
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                putExtra(Intent.EXTRA_SUBJECT, "课隙 日志与建议")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            ctx.startActivity(Intent.createChooser(send, "导出日志与建议"))
                        }.onFailure { actions.toast("✗ 导出失败：${it.message ?: "未知错误"}") }
                            .also { diagBusy = false }
                    }
                }) { Text("分享") }
            },
            dismissButton = {
                TextButton(onClick = { diagPreview = null }) { Text("取消") }
            }
        )
    }

    if (restoreConfirm) {
        AlertDialog(
            onDismissRequest = { restoreConfirm = false },
            title = { Text("从备份恢复？") },
            text = {
                Text("会先清空当前所有学期、课表和课程，再用备份覆盖。\n此操作不可撤销。")
            },
            confirmButton = {
                TextButton(onClick = {
                    restoreConfirm = false
                    files.pickRestore()
                }) { Text("选择备份文件") }
            },
            dismissButton = {
                TextButton(onClick = { restoreConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}