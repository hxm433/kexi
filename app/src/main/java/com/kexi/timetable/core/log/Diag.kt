package com.kexi.timetable.core.log

import android.content.Context

/**
 * 诊断日志的**门面**：把纯内存的 [DiagLog] 与磁盘侧的 [DiagStore] 拼起来。
 *
 * 为什么需要这一层：
 * - [DiagLog] 不能在 JVM 单测里碰 `android.*`，所以它不带 `Context`；
 * - 但「崩溃要落盘」「导出要写文件」「切后台要存快照」都需要 `Context`；
 * - 于是所有需要 `Context` 的组合动作集中在这里，调用方只认这一个入口。
 *
 * 单例持有 `Application` 引用（不是 Activity），不会泄漏。
 * 在 [KexiApp.onCreate] 里 [init] 一次。
 */
object Diag {

    /**
     * 单例持有的诊断存储。
     *
     * `DiagStore` 内部保存的是 `ctx.applicationContext`（见 [init]），生命周期与进程相同，
     * 不存在 Activity 泄漏。lint 只看到「static 字段的类型里有 Context」就报警，
     * 无法分辨 Application 与 Activity —— 属误报，此处显式标注。
     */
    @Suppress("StaticFieldLeak")
    private var store: DiagStore? = null

    /** 在 `Application.onCreate` 调用。 */
    fun init(ctx: Context) {
        store = DiagStore(ctx.applicationContext)
    }

    fun setVerbosity(v: DiagLog.Verbosity) = DiagLog.setVerbosity(v)

    // ── 崩溃 ────────────────────────────────────────────────────────

    /**
     * 记录崩溃并**立即落盘**。
     *
     * 崩溃时进程马上要被系统杀掉，来不及等用户点导出，所以这里必须同步写。
     * 写失败也不抛（诊断工具不该在崩溃路径上再制造异常）。
     */
    fun recordCrash(t: Throwable) {
        val info = DiagLog.CrashInfo(
            at = System.currentTimeMillis(),
            type = t::class.java.name,
            message = t.message ?: "（无消息）",
            stack = t.stackTraceToString()
        )
        DiagLog.markCrash(info)
        val s = store ?: return
        val text = DiagReport.build(
            entries = DiagLog.snapshot(),
            env = DiagReport.environment(s.contextForEnv()),
            userNote = "",
            crash = info
        )
        s.writeCrash(text, info.at)
    }

    /**
     * 上次进程是否崩溃过。**同时看内存与磁盘**：
     * 崩溃发生在旧进程，那个进程的 `crash` 变量随进程消失；
     * 只看内存的话，「上次闪退过」永远不提示，而崩溃文件已经躺在 cache 里没人导。
     */
    fun hadCrash(): Boolean = DiagLog.hadCrash() || store?.hasCrashFile() == true

    /**
     * 启动时把上次的崩溃读回内存。
     *
     * 让用户「崩溃后过几小时才重新打开」也能导出崩溃现场。
     */
    fun restorePendingCrash() {
        if (DiagLog.hadCrash()) return
        val s = store ?: return
        val text = s.readCrashFile() ?: return
        // 崩溃文件里是完整报告；这里只还原摘要到内存（完整堆栈导出时从文件附上）
        val msg = text.lineSequence()
            .firstOrNull { it.trimStart().startsWith("消息:") }
            ?.substringAfter("消息:")?.trim().orEmpty()
        DiagLog.markCrash(
            DiagLog.CrashInfo(
                at = System.currentTimeMillis(),
                type = "（上次运行的崩溃）",
                message = msg.ifBlank { "（未记录）" },
                stack = "",
                restored = true
            )
        )
    }

    fun clearCrash() {
        DiagLog.clearCrashFlag()
        store?.clearCrashFiles()
        store?.deleteSession()
    }

    fun readCrashFileText(): String? = store?.readCrashFile()

    // ── 会话快照（跨进程保留）────────────────────────────────────────

    /**
     * 切后台时保存一次会话快照。
     *
     * 这是「跨进程保留」的全部实现：低频（前后台切换）、单文件（覆盖式）、
     * 不累积。用户「遇到问题 → 锁屏 / 切走 → 几小时后回来导出」时，
     * 事件链不会断。
     */
    fun saveSession() {
        val s = store ?: return
        val entries = DiagLog.snapshot()
        if (entries.isEmpty()) return
        s.writeSession(DiagReport.buildSession(entries))
    }

    /** 启动时恢复会话快照。返回恢复条数（0 表示没有或本次进程已有事件）。 */
    fun restoreSession(): Int {
        val s = store ?: return 0
        val text = s.readSession() ?: return 0
        return DiagLog.restoreSession(DiagSessionCodec.parse(text))
    }

    // ── 导出 ────────────────────────────────────────────────────────

    /**
     * 生成导出文本（不写文件），供「导出前预览」使用。
     *
     * @param dropEntryAt 要在导出时**剔除**的事件时间戳集合。
     *   用户可能在预览里看到某条含个人信息、不想带出去（脱敏已尽力，
     *   但用户的课程名/教师名本身保留着 —— 那是他自愿写的内容）。
     *   剔除粒度是「整条事件」，比逐字编辑实用。
     * @param dropEnvWithoutCrash 是否连环境信息一起去掉（极端隐私需求）。
     */
    fun buildExportText(
        userNote: String,
        dropEntryAt: Set<Long> = emptySet(),
        dropEnvWithoutCrash: Boolean = false
    ): String {
        val s = store
        val env = if (!dropEnvWithoutCrash && s != null) {
            DiagReport.environment(s.contextForEnv())
        } else {
            emptyList()
        }
        val crash = DiagLog.lastCrash()
        val entries = DiagLog.snapshot().filterNot { it.at in dropEntryAt }
        val header = DiagReport.build(
            entries = entries,
            env = env,
            userNote = userNote,
            crash = crash
        )
        val crashFile = if (crash != null) readCrashFileText() else null
        return if (crashFile.isNullOrBlank()) {
            header
        } else {
            // 上次崩溃的**完整堆栈**在磁盘文件里（内存只留摘要）。
            // 原样附在后面，避免「导出后堆栈没了」——堆栈恰恰是定位闪退最关键的东西。
            buildString {
                append(header)
                appendLine()
                appendLine()
                appendLine("=".repeat(48))
                appendLine("【上次崩溃的完整现场】（原样附上，含完整堆栈）")
                appendLine("=".repeat(48))
                appendLine(crashFile)
            }
        }
    }

    /** 写导出文件。 */
    fun writeExport(text: String): java.io.File? {
        val s = store ?: return null
        val stamp = DiagReport.formatTime(System.currentTimeMillis())
            .replace(":", "").replace("-", "").replace(" ", "-").replace(".", "")
        return runCatching { s.writeExport(text, stamp) }.getOrNull()
    }

    fun clearOldExports() {
        store?.clearOldExports()
    }
}