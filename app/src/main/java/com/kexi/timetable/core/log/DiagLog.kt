package com.kexi.timetable.core.log

import java.util.ArrayDeque

/**
 * 诊断日志的**纯内存**部分：环形缓冲 + 事件记录。
 *
 * ## 这个类刻意不 import 任何 `android.*`
 *
 * 原来它带 `Context` 参数（`hadCrash(ctx)` / `recordCrash(ctx, t)`），
 * 导致单测只能传 `null`、磁盘分支从未被覆盖。现在文件操作全部交给 [DiagStore]，
 * 本类退化成纯粹的数据结构，可以在 JVM 上完整测试。
 *
 * ## 为什么不随时写盘
 *
 * 需求原话：「日志不能随时记录，只能在需要时（有问题、bug、报错、闪退等等）」。
 *
 * 常见做法「每次事件 append 到文件」有三个真实代价：
 * 1. **磁盘写入开销** —— 课表拖动、渲染是高频路径，每条写文件会掉帧；
 * 2. **隐私面扩大** —— 文件长期滞留，可能被系统备份带上云；
 * 3. **日志膨胀** —— 用久了文件几 MB。
 *
 * 所以：**事件只进内存环形缓冲**。变成文件只有三个时机：
 * - 用户点「导出日志与建议」（[DiagStore.writeExport]）
 * - 前后台切换时写**一份**会话快照（[DiagStore.writeSession]，覆盖同一文件）
 * - 进程未捕获异常（[markCrash] 由调用方配合 [DiagStore.writeCrash] 落盘）
 *
 * 会话快照是「跨进程保留」的实现方式：它不是持续写盘，而是每次切后台写一次、
 * 且永远覆盖同一个文件，因此文件不会累积、也不会带来高频 IO。
 *
 * ## 记录详细程度
 *
 * 由 [setVerbosity] 控制，对应设置页三档：
 *
 * | 档位 | 容量 | 记录 INFO | 适用 |
 * |---|---|---|---|
 * | 精简 | 100 | 否 | 只要知道出过什么错 |
 * | 标准（默认） | 300 | 是 | 多数情况 |
 * | 详细 | 800 | 是 | 复现难的问题 |
 *
 * ## 线程安全
 *
 * 日志可能从主线程、IO 线程、WorkManager 线程同时写入。
 * 用 `synchronized` 保护 `ArrayDeque` —— 每条操作只有几微秒，不会造成可感知阻塞。
 */
object DiagLog {

    /** 记录详细程度。序号即设置页下标，便于与 Settings 的 Int 直连。 */
    enum class Verbosity(val capacity: Int, val keepInfo: Boolean) {
        COMPACT(100, false),
        STANDARD(300, true),
        VERBOSE(800, true);

        companion object {
            fun of(index: Int): Verbosity = entries.getOrElse(index) { STANDARD }
        }
    }

    enum class Level { INFO, WARN, ERROR, CRASH }

    data class Entry(
        val at: Long,
        val level: Level,
        val tag: String,
        val message: String,
        val detail: String? = null
    ) {
        fun render(): String = buildString {
            append(DiagReport.formatTime(at))
            append("  ")
            append(level.name.padEnd(5))
            append("  ")
            append(tag)
            append(": ")
            append(message)
            if (!detail.isNullOrBlank()) {
                append("  |  ")
                append(detail)
            }
        }
    }

    data class CrashInfo(
        val at: Long,
        val type: String,
        val message: String,
        val stack: String,
        /** true 表示这条是从磁盘崩溃快照恢复的，堆栈不在内存里。 */
        val restored: Boolean = false
    )

    @Volatile
    private var verbosity = Verbosity.STANDARD
    private var buffer = ArrayDeque<Entry>(verbosity.capacity)
    private val lock = Any()

    @Volatile
    private var crash: CrashInfo? = null

    /**
     * 切换详细程度。
     *
     * 缩容时保留**最新的**那部分 —— 诊断价值集中在「出事前后」，留最旧的没有意义。
     */
    fun setVerbosity(v: Verbosity) {
        synchronized(lock) {
            if (v == verbosity) return
            verbosity = v
            if (buffer.size > v.capacity) {
                val list = buffer.toList().takeLast(v.capacity)
                buffer = ArrayDeque<Entry>(v.capacity).apply { addAll(list) }
            }
        }
    }

    fun verbosity(): Verbosity = verbosity

    /** 当前容量（供测试与设置页提示）。 */
    fun capacity(): Int = verbosity.capacity

    /** 记录一条。消息与细节都会脱敏，调用方不必自己处理。 */
    fun log(level: Level, tag: String, message: String, detail: String? = null) {
        synchronized(lock) {
            // 精简档不记 INFO：用户只要知道出过什么错，不需要日常节点
            if (level == Level.INFO && !verbosity.keepInfo) return
            val entry = Entry(
                at = System.currentTimeMillis(),
                level = level,
                tag = tag,
                message = LogSanitizer.sanitize(message),
                detail = detail?.let { LogSanitizer.sanitize(it) }
            )
            if (buffer.size >= verbosity.capacity) buffer.removeFirst()
            buffer.addLast(entry)
        }
    }

    fun info(tag: String, message: String, detail: String? = null) =
        log(Level.INFO, tag, message, detail)

    fun warn(tag: String, message: String, detail: String? = null) =
        log(Level.WARN, tag, message, detail)

    fun error(tag: String, message: String, detail: String? = null) =
        log(Level.ERROR, tag, message, detail)

    /**
     * **只在「详细」档记录**的轻量节点。
     *
     * 用途：页面切换、周次切换这类「高频但对复现问题有用」的事件。
     * 「标准」档不记它们 —— 否则 300 条缓冲会被导航事件占满，
     * 真正要看的错误被挤掉（这是比「记录不全面」更糟的失败模式）。
     *
     * 只有在用户主动选「详细」时才认为他愿意用容量换信息量。
     */
    fun verbose(tag: String, message: String, detail: String? = null) {
        // verbosity 是 @Volatile：读一次就够。这里不加锁 —— log() 内部已有锁；
        // 极端竞态下最多多记一条 INFO，无正确性影响。
        if (verbosity != Verbosity.VERBOSE) return
        log(Level.INFO, tag, message, detail)
    }

    /** 记异常：消息取异常类名 + 脱敏消息，堆栈压成单行摘要（完整堆栈只在崩溃时留）。 */
    fun error(tag: String, message: String, t: Throwable) =
        log(Level.ERROR, tag, message, detail = throwableDetail(t))

    fun warn(tag: String, message: String, t: Throwable) =
        log(Level.WARN, tag, message, detail = throwableDetail(t))

    private fun throwableDetail(t: Throwable): String =
        "${LogSanitizer.sanitizeThrowable(t)} @ ${topFrame(t)}"

    /** 取堆栈最顶部的应用内帧，比整条堆栈有用得多（一行就够定位）。 */
    private fun topFrame(t: Throwable): String =
        t.stackTrace.firstOrNull { it.className.startsWith("com.kexi.") }
            ?.let { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            ?: t.stackTrace.firstOrNull()?.let {
                "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
            }
            ?: "（无堆栈）"

    /** 快照当前缓冲区（旧 → 新）。 */
    fun snapshot(): List<Entry> = synchronized(lock) { buffer.toList() }

    /** 清空。 */
    fun clear() = synchronized(lock) { buffer.clear() }

    /**
     * 从会话快照恢复事件链（跨进程）。
     *
     * 规则：**只在本次进程还没记过任何事件时恢复**。
     * 否则用户切后台再回来，会把上一份快照又叠一遍，出现重复事件。
     */
    fun restoreSession(entries: List<Entry>): Int {
        synchronized(lock) {
            if (buffer.isNotEmpty()) return 0
            val take = entries.takeLast(verbosity.capacity)
            buffer.addAll(take)
            return take.size
        }
    }

    /** 记录崩溃信息。**不落盘** —— 落盘由调用方通过 [DiagStore] 完成。 */
    fun markCrash(info: CrashInfo) {
        crash = info
        log(Level.CRASH, "Crash", info.message, detail = info.type)
    }

    fun hadCrash(): Boolean = crash != null

    fun lastCrash(): CrashInfo? = crash

    fun clearCrashFlag() {
        crash = null
    }
}