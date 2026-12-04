package com.kexi.timetable.importer

import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf


/**
 * 系统分享收件箱。
 *
 * 别的 App 里「分享 → 课隙」时，MainActivity 把文本/文件放进来；
 * 导入页启动时取走，直接进解析。没有这个，分享功能就只是"打开了 App"。
 */
object ShareInbox {

    /**
     * 外部应用可以直接 startActivity 把任意内容塞进来，**必须有上限**：
     * 一段几百 MB 的文本会让解析器直接把内存吃光。
     * 2M 字符 ≈ 十几页课表，正常分享远达不到。
     */
    private const val MAX_TEXT_CHARS = 2_000_000

    /** 分享进来的纯文本（复制的课表）。 */
    @Volatile
    var pendingText: String? = null
        private set

    /** 分享进来的文件 URI（截图、CSV）。 */
    @Volatile
    var pendingUri: Uri? = null
        private set

    /** 分享被拒的原因（类型/来源），由界面转成提示。 */
    @Volatile
    var pendingRejection: String? = null
        private set

    /**
     * 每收到一次新分享 +1。
     *
     * App 已经在前台时 `onNewIntent` 不会再跑组合里的 `LaunchedEffect(Unit)`，
     * 界面读这个值才能重新取件；只用普通字段不会触发重组。
     */
    private val _version = mutableIntStateOf(0)
    val version: Int get() = _version.intValue

    fun putText(text: String?) {
        if (text.isNullOrBlank()) return
        // 一条分享只处理一种内容：避免文本和文件同时被消费、连续弹两次解析
        pendingUri = null
        pendingRejection = null
        // 超长直接截断，不把内存压力带进解析器
        pendingText = if (text.length > MAX_TEXT_CHARS) text.substring(0, MAX_TEXT_CHARS) else text
        _version.intValue++
    }

    fun putUri(uri: Uri?) {
        if (uri == null) return
        pendingText = null
        pendingRejection = null
        pendingUri = uri
        _version.intValue++
    }

    fun reject(reason: String) {
        pendingText = null
        pendingUri = null
        pendingRejection = reason
        _version.intValue++
    }

    fun consumeText(): String? = pendingText.also { pendingText = null }

    fun consumeUri(): Uri? = pendingUri.also { pendingUri = null }

    fun consumeRejection(): String? = pendingRejection.also { pendingRejection = null }
}
