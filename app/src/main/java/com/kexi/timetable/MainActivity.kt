package com.kexi.timetable

import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kexi.timetable.importer.ShareInbox
import com.kexi.timetable.reminder.ReminderScheduler
import com.kexi.timetable.ui.KexiRoot
import com.kexi.timetable.ui.NavInbox
import com.kexi.timetable.ui.SplashScreen

class MainActivity : ComponentActivity() {

    /**
     * 通知权限请求器。
     *
     * 原来用 `requestPermissions(...)` + `onRequestPermissionsResult` 这对 API ——
     * 两者在 androidx.activity 1.9 均已标记 deprecated（编译期会有两条 warning），
     * 且 `registerForActivityResult` 必须在 `onCreate` 之前（即字段初始化时）注册，
     * 写在 onCreate 里会在重建后抛 IllegalStateException。
     *
     * 行为等价：仍在 onCreate 里判断并请求同一种权限，拒绝后仍弹同一条提示。
     */
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                // 拒绝后不再反复弹系统框（系统也会自动屏蔽），改为一次性说明去处。
                // 常驻状态见设置页「可靠性 → 通知未开启」，那里有直达开关的入口。
                Toast.makeText(
                    this,
                    "未授予通知权限，课前提醒不会显示。可在 设置 → 应用 → 通知 中开启。",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 只在「首次创建」时收取分享内容。
        //
        // Activity 未声明 configChanges，旋转屏幕/改字号/切深色都会销毁重建并再次进 onCreate，
        // 而系统保留的是同一个 SEND intent。若不加 savedInstance 判断，重建就会把同一份
        // 分享内容重新投进 ShareInbox，导入面板在用户已进入校对页后再弹一次。
        if (savedInstanceState == null) {
            handleShare(intent)
            handleNavigation(intent)
        }
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // 首帧之后再排提醒：WorkManager 初始化会开 SQLite，不该压在启动路径上
        lifecycleScope.launch {
            delay(1200)
            withContext(Dispatchers.IO) {
                runCatching {
                    ReminderScheduler(applicationContext).rescheduleAll()
                }
            }
        }
        setContent {
            // 系统 Splash 退场 → 盖一层 App 内启动动画 → 首帧后 240ms 淡入主界面。
            // 等一帧再交接（不是人为延时）：LaunchedEffect 可能在首帧绘制前就跑到，
            // 那样 Splash 一帧都画不出来，交接就成了纯阻塞。
            var ready by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                ready = true
            }
            Crossfade(targetState = ready, animationSpec = tween(240), label = "splash") { shown ->
                if (shown) KexiRoot() else SplashScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
        // App 在前台时点通知：singleTask 不会重建，只会走这里。
        // 必须重新解析，否则「点了没反应」。
        handleNavigation(intent)
    }

    /**
     * 处理「从通知点进来」的跳转意图。
     *
     * 只认显式 action + 合法 id，不信任任何外部可构造的字段：
     * 这条路径本身就是 exported Activity 的入口，别的 App 也能发同样的 Intent。
     * 拿到的是 id 而非数据，最终仍由 ViewModel 按 id 查库，越权拿不到别的数据。
     */
    private fun handleNavigation(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            ACTION_OPEN_COURSE -> {
                val id = intent.getLongExtra(EXTRA_COURSE_ID, -1L)
                if (id > 0L) {
                    NavInbox.openCourse(id, intent.getIntExtra(EXTRA_DAY_OF_WEEK, 1))
                }
            }
        }
    }

    /**
     * 别的 App「分享 → 课隙」时把内容收进 [ShareInbox]。
     *
     * 只收不解析：解析要等界面起来（解析器需要学期、节次方案）。
     * 外部来源一律先校验：只收 `content://`，只认课表相关 MIME；
     * 体积上限在读取时由 `CappedStream` 兜底。
     */
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val type = intent.type?.lowercase().orEmpty()

        // 文本分享：有 EXTRA_TEXT 才收。部分 App 用 text/* 分享文件（只给 EXTRA_STREAM），
        // 这时不能在这里直接 return，要继续走文件分支。
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (type.startsWith("text/") && !text.isNullOrBlank()) {
            ShareInbox.putText(text)
            return
        }

        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: return ShareInbox.reject("分享内容里没有可读取的文件")
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
            return ShareInbox.reject(
                "不支持的分享来源（${uri.scheme ?: "无 scheme"}），请用系统分享或文件选择器"
            )
        }
        if (!isSupportedShareType(type)) {
            return ShareInbox.reject("不支持的文件类型：$type")
        }
        ShareInbox.putUri(uri)
    }

    /** 课隙能解析的 MIME 白名单；空类型交给魔数分发。 */
    private fun isSupportedShareType(type: String): Boolean {
        if (type.isBlank() || type == "*/*" || type == "application/octet-stream") return true
        if (type.startsWith("image/") || type.startsWith("text/")) return true
        return type in setOf(
            "application/pdf",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/zip"
        )
    }

    companion object {
        /** 打开某门课的详情。通知用。 */
        const val ACTION_OPEN_COURSE = "com.kexi.timetable.action.OPEN_COURSE"


        const val EXTRA_COURSE_ID = "courseId"
        const val EXTRA_DAY_OF_WEEK = "dayOfWeek"
    }
}
