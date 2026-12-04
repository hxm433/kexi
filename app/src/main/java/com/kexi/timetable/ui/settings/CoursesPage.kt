package com.kexi.timetable.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.importer.ImportViewModel
import com.kexi.timetable.ui.components.SettingsCard
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.vm.AppState


@Composable
internal fun CoursesPage(
    state: AppState,
    actions: DataActions,
    glass: GlassStyle,
    onEdit: (CourseWithSlots) -> Unit
) {
    val sorted = remember(state.courses) { state.courses.sortedBy { it.course.name } }
    SettingsCard(glass, title = "全部课程（${sorted.size}）") {
        if (sorted.isEmpty()) {
            Text("还没有课程", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        sorted.forEach { c ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(c.course.name, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        buildString {
                            append("${c.slots.size} 个时段")
                            if (c.course.teacher.isNotBlank()) append(" · ${c.course.teacher}")
                            if (c.course.room.isNotBlank()) append(" · ${c.course.room}")
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "编辑",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .pressable { onEdit(c) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
                Text(
                    "删除",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .pressable { actions.deleteCourse(c.course.id) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

/** 文件选择器只能在组合里创建，所以集中在这里，一次建好给数据页用。 */
internal class FileActions(
    val import: () -> Unit,
    val exportIcs: () -> Unit,
    val exportCsv: () -> Unit,
    val backup: () -> Unit,
    val pickRestore: () -> Unit
)

@Composable
internal fun rememberFileActions(actions: DataActions, semesterName: String): FileActions {
    // 和主界面共用同一个 ImportViewModel（同一 Activity scope），
    // 所以从设置页导入也会走同一套校对页
    val importVm: ImportViewModel = viewModel()
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importVm.parseUri(it) }
    }
    val createIcs = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/calendar")
    ) { uri -> uri?.let { actions.exportTo(it, "ics") { msg -> actions.toast(msg) } } }
    val createCsv = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> uri?.let { actions.exportTo(it, "csv") { msg -> actions.toast(msg) } } }
    val createJson = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { actions.exportTo(it, "json") { msg -> actions.toast(msg) } } }
    val openBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { actions.restoreFrom(it) { msg -> actions.toast(msg) } } }

    return remember(createIcs, createCsv, createJson, open, openBackup, semesterName) {
        FileActions(
            import = { open.launch(arrayOf("*/*")) },
            exportIcs = { createIcs.launch("kexi_$semesterName.ics") },
            exportCsv = { createCsv.launch("kexi_$semesterName.csv") },
            backup = { createJson.launch("kexi_backup.json") },
            pickRestore = { openBackup.launch(arrayOf("application/json", "*/*")) }
        )
    }
}