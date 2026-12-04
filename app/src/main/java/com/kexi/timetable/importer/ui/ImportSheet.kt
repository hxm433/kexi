package com.kexi.timetable.importer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kexi.timetable.ui.glass.GlassMotion
import com.kexi.timetable.ui.glass.GlassPanel
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.glass.pressable
import com.kexi.timetable.ui.glass.rememberHaptics
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.text.style.TextOverflow

/**
 * 导入入口面板。
 *
 * 通道收敛成三个按钮（截图 / 文件 / 粘贴）：
 * 文件那一个按**魔数**自动分发到 PDF、docx、HTML、CSV、ics，
 * 用户不需要知道自己的文件是哪种格式 —— 这正是这套解析器的价值。
 *
 * 网页导入（内置 WebView 去学校教务系统抓取）已移除：各校系统差异太大，
 * 抓取成功率低且要用户自己找入口，不如让用户把课表页另存为 PDF / HTML 后走「选择文件」。
 */
@Composable
fun ImportSheet(
    glass: GlassStyle,
    onDismiss: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onPaste: (String) -> Unit,
    /**
     * 上一次解析失败的原因。
     *
     * 原来只弹 toast：一句「图片里没识别出文字」响一下就消失，
     * 用户既读不完也不知道下一步做什么，观感就是「点了没反应」。
     * 这里把它常驻在面板里，重试入口就在旁边。
     */
    errorText: String? = null
) {
    val haptics = rememberHaptics()
    var pasteOpen by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            GlassPanel(
                modifier = Modifier.fillMaxWidth(),
                style = glass.copy(cornerRadiusPx = 84f)
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 16.dp)
                ) {
                    Text(
                        "导入课表",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        // 一行放得下是硬要求：原来这句「支持截图 / PDF / Word / Excel /
                        // HTML / CSV / ics，按内容自动识别」在 411dp 屏上就已经顶到边界，
                        // 360dp 屏必然折成两行，把面板撑高、看着像排版坏了。
                        // 格式清单在下面两张卡片的副标题里已经写全，这里只说结论。
                        "自动识别格式，不用挑类型",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 上一次失败的原因常驻显示，不靠 toast 一闪而过。
                    if (!errorText.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        ) {
                            Text(
                                "✗ $errorText",
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))

                    // 两个入口必须等高。
                    //
                    // 原来用 Row + weight 只约束了宽度，高度各由内容撑开：
                    // 右侧副标题「PDF / Word / Excel / HTML / CSV」比左侧长，
                    // 折成两行就把那张卡片顶高了 20dp，肉眼一眼就看出不对称。
                    // IntrinsicSize.Min 让 Row 按最高的那张统一，再给子项 fillMaxHeight。
                    Row(
                        modifier = Modifier.height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ImportTile(
                            "截图识别", "课表截图 / 照片", "🖼",
                            Modifier.weight(1f).fillMaxHeight()
                        ) {
                            haptics.tick(); onPickImage()
                        }
                        ImportTile(
                            // 副标题必须一行放得下。
                            //
                            // 原来写全「PDF / Word / Excel / HTML / CSV」，在 411dp 屏上
                            // 折成两行（"PDF / Word / Excel / HTML /" + "CSV"），
                            // 把右侧卡片顶高 14dp，和左侧的「课表截图 / 照片」明显不齐。
                            // 具体格式在面板副标题已经交代过，这里只要说明「都能选」。
                            "选择文件", "PDF / 文档 / 表格", "📄",
                            Modifier.weight(1f).fillMaxHeight()
                        ) {
                            haptics.tick(); onPickFile()
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    ImportTile("粘贴文本", "复制的课表文本", "📋", Modifier.fillMaxWidth()) {
                        haptics.tick(); pasteOpen = !pasteOpen
                    }

                    AnimatedVisibility(
                        visible = pasteOpen,
                        enter = fadeIn(tween(GlassMotion.COLOR_MS)) +
                            expandVertically(tween(GlassMotion.BASE_MS)),
                        exit = fadeOut(tween(GlassMotion.COLOR_MS)) +
                            shrinkVertically(tween(GlassMotion.BASE_MS))
                    ) {
                        Column {
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = pasteText,
                                onValueChange = { pasteText = it },
                                modifier = Modifier.fillMaxWidth().height(130.dp),
                                placeholder = {
                                    Text(
                                        "粘贴到这里…\n每行一门课，例如：高等数学|张伟|教三201|1|1|2|1-16",
                                        fontSize = 11.sp
                                    )
                                },
                                textStyle = TextStyle(fontSize = 12.sp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.primary)
                                    .pressable {
                                        if (pasteText.isNotBlank()) {
                                            haptics.tick()
                                            onPaste(pasteText)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "解析这段文本",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        // 结论先给、细则后置：原来这句 40 个字在窄屏折成两行，
// 把面板又顶高一截。核心信息只有「先校对、确认后才写入」。
                        "解析后先进校对页，确认才写入课表",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ImportTile(
    title: String,
    subtitle: String,
    icon: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f))
            .pressable(onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Text(icon, fontSize = 18.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            subtitle,
            // 副标题最多两行，超出省略：否则文案再长一点会把卡片撑得更高，
            // 而它只是补充说明，不值得占三行。
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            // 行高固定：不同文案折行后行距一致，两张卡片看起来才是同一套组件
            lineHeight = 14.sp
        )
    }
}
