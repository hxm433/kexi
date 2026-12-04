package com.kexi.timetable.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kexi.timetable.data.prefs.Settings
import com.kexi.timetable.ui.components.ActionChip
import com.kexi.timetable.ui.components.SegmentRow
import com.kexi.timetable.ui.components.SettingsCard
import com.kexi.timetable.ui.components.SwitchRow
import com.kexi.timetable.ui.glass.GlassCapability
import com.kexi.timetable.ui.glass.GlassStyle
import com.kexi.timetable.ui.vm.AppState



@Composable
internal fun PersonalizePage(state: AppState, actions: AppearanceActions, s: Settings, glass: GlassStyle) {
    // 版本 + 渲染能力：出问题时能一眼确认「装的是不是这个包」「设备走的是不是硬件折射」
    val ctx = LocalContext.current
    val versionName = remember {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull() ?: "?"
    }
    val refractionMode = if (GlassCapability.shaderSupported) {
        "硬件折射"
    } else {
        // shaderSupported=false 不再只代表低版本：模拟器/软件 GPU 上 AGSL
        // 会「构造成功但输出纯色」，所以统一走预模糊壁图的位图玻璃路径。
        "位图玻璃（兼容模式）"
    }
    Text(
        "v$versionName · ${refractionMode} · 玻璃${if (s.glassEnabled) "开" else "关"}",
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 18.dp, top = 4.dp, bottom = 2.dp)
    )

    // 深浅色放最上面：它是最常改的一项，之前在「时间与显示」里，用户找不到
    SettingsCard(glass, title = "主题", index = 0) {
        SegmentRow("深浅", listOf("跟随系统", "浅色", "深色"), s.themeMode) { actions.setThemeMode(it) }
        SwitchRow("动态配色", s.dynamicColor) { actions.setDynamicColor(it) }
        Spacer(Modifier.height(6.dp))
        Text(
            "「跟随系统」会随手机的深色模式自动切换，也可以固定成白天或黑夜。",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    SettingsCard(glass, title = "液态玻璃", index = 1) {
        SwitchRow("启用", s.glassEnabled) { actions.setGlassEnabled(it) }
        SegmentRow("透明度", listOf("更透", "默认", "更实"), s.blurLevel) { actions.setBlur(it) }
        SegmentRow("边缘折射", listOf("关闭", "默认", "增强"), s.refractionLevel) { actions.setRefraction(it) }
        SwitchRow("边缘色散", s.aberration) { actions.setAberration(it) }
        SwitchRow("深度效果", s.depth) { actions.setDepth(it) }
        SegmentRow("可读性增强", listOf("关闭", "默认", "增强"), s.readabilityLevel) { actions.setReadability(it) }
        SegmentRow("对比度", listOf("较低", "默认", "较高"), s.contrastLevel) { actions.setContrast(it) }
        SegmentRow("饱和度", listOf("较低", "默认", "较高"), s.saturationLevel) { actions.setSaturation(it) }
        Spacer(Modifier.height(6.dp))
        Text(
            "关掉「启用」会撤掉壁纸，全部面板退回纯色卡片。镜片折射需要 Android 13+。",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    SettingsCard(glass, title = "交互", index = 2) {
        SwitchRow("动效", s.animeEnabled) { actions.setAnime(it) }
        SwitchRow("震动反馈", s.hapticsEnabled) { actions.setHaptics(it) }
        Spacer(Modifier.height(6.dp))
        Text(
            "关掉动效后所有过渡变成瞬变（无障碍要求）；震动只影响长按拖动。",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    SettingsCard(glass, title = "壁纸", index = 2) {
        SegmentRow(
            "壁纸", listOf("极夜", "暖霞", "苔原", "相册"),
            s.wallpaperId.coerceIn(0, 3)
        ) { actions.setWallpaper(it) }

        Spacer(Modifier.height(6.dp))
        val ctx = LocalContext.current
        val pickImage = rememberLauncherForActivityResult(
            ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            uri?.let {
                // 拿持久权限，否则重启后读不到这张图
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(
                        it, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                actions.setWallpaperUri(it.toString())
            }
        }
        ActionChip("从相册选择图片") {
            pickImage.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        if (s.wallpaperId == 3) {
            Spacer(Modifier.height(4.dp))
            SegmentRow(
                "背景清晰度", listOf("清晰", "轻微", "柔和"),
                s.wallpaperSharpness.coerceIn(0, 2)
            ) { actions.setWallpaperSharpness(it) }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            when {
                s.wallpaperId != 3 -> "选「相册」后可以换成自己的图片。"
                s.wallpaperUri == null -> "还没选图片，点上面的按钮挑一张。"
                else -> "已使用相册图片 · 默认原图直出，只压一层薄纱保证文字清楚；觉得太花可以调成「柔和」。"
            },
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}