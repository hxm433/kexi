package com.kexi.timetable.core.log

import android.content.Context
import java.io.File

/**
 * 诊断日志的**磁盘侧**仓储。
 *
 * ## 为什么要把文件操作从 [DiagLog] 拆出来
 *
 * 原来的 `DiagLog` 是个单例，却有几个方法必须传 `Context`（`hadCrash(ctx)` /
 * `restorePendingCrash(ctx)` / `recordCrash(ctx, t)`）。后果有两个：
 * 1. 单测只能传 `null` 走内存分支，磁盘分支完全没被覆盖过；
 * 2. 「日志」这个纯数据的职责，和「写哪个目录、怎么删文件」混在一起。
 *
 * 现在拆成两边：
 * - [DiagLog]：纯内存，不 import 任何 `android.*`，可完整单测；
 * - 本类：所有文件操作，唯一入口，集中处理「静默失败」。
 *
 * ## 静默失败是刻意的
 *
 * 本模块是诊断工具，它的失败绝不允许变成新故障：读崩溃文件失败、删旧文件失败，
 * 都不影响用户用课表；但若抛出去，会在「本来就有问题」的时刻再叠加一次崩溃。
 * 全部用 [runCatching] 包住，失败即放弃。
 *
 * ## 三类文件
 *
 * | 文件 | 何时写 | 用途 |
 * |---|---|---|
 * | `crash-<ts>.txt` | 崩溃当场 | 完整崩溃现场，含堆栈 |
 * | `session.txt` | 前后台切换时（覆盖式） | 让「遇到问题 → 几小时后才导出」不丢事件链 |
 * | `share/课隙日志-<ts>.txt` | 用户点导出 | 交给系统分享 |
 */
class DiagStore(private val ctx: Context) {

    /** 供 [DiagReport.environment] 采集设备信息用（只读 `Build` 等静态字段，无隐私）。 */
    fun contextForEnv(): Context = ctx

    /** 崩溃目录。放 cache 下：不进系统备份、不进云同步。 */
    fun crashDir(): File = File(ctx.cacheDir, "diag").apply { runCatching { mkdirs() } }

    /** 会话快照文件（单文件，覆盖写）。 */
    fun sessionFile(): File = File(crashDir(), "session.txt")

    // ── 崩溃文件 ─────────────────────────────────────────────────────

    fun writeCrash(text: String, atMillis: Long): File? = runCatching {
        val f = File(crashDir(), "crash-$atMillis.txt")
        f.writeText(text, Charsets.UTF_8)
        f
    }.getOrNull()

    /** 最旧的一个崩溃文件。按文件名排序即可（文件名里是毫秒时间戳）。 */
    fun oldestCrashFile(): File? = runCatching {
        crashDir().listFiles()
            ?.filter { it.name.startsWith("crash-") && it.name.endsWith(".txt") }
            ?.minByOrNull { it.name }
    }.getOrNull()

    fun hasCrashFile(): Boolean = oldestCrashFile() != null

    fun readCrashFile(): String? = runCatching {
        oldestCrashFile()?.readText(Charsets.UTF_8)
    }.getOrNull()

    fun clearCrashFiles() {
        runCatching {
            crashDir().listFiles()
                ?.filter { it.name.startsWith("crash-") }
                ?.forEach { it.delete() }
        }
    }

    // ── 会话快照（跨进程保留事件链）──────────────────────────────────

    /**
     * 写会话快照。**覆盖**同一个文件，不累积 —— 这是它能满足「日志不随时写盘」的关键：
     * 只在前后台切换这种低频时刻写一次，且永远只有一个文件，不会越写越多。
     */
    fun writeSession(text: String) {
        runCatching { sessionFile().writeText(text, Charsets.UTF_8) }
    }

    fun readSession(): String? = runCatching {
        sessionFile().takeIf { it.exists() }?.readText(Charsets.UTF_8)
    }.getOrNull()

    fun deleteSession() {
        runCatching { sessionFile().delete() }
    }

    // ── 导出文件 ─────────────────────────────────────────────────────

    private fun shareDir(): File = File(ctx.cacheDir, "share").apply { runCatching { mkdirs() } }

    fun writeExport(text: String, stamp: String): File {
        val f = File(shareDir(), "课隙日志-$stamp.txt")
        f.writeText(text, Charsets.UTF_8)
        return f
    }

    /** 清理历史导出文件，避免 cache 里堆一坨。 */
    fun clearOldExports() {
        runCatching {
            shareDir().listFiles()
                ?.filter { it.name.startsWith("课隙日志-") }
                ?.forEach { it.delete() }
        }
    }
}