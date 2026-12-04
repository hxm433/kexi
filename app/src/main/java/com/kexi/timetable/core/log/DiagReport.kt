package com.kexi.timetable.core.log

import android.content.Context
import android.os.Build
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 崩溃与异常记录器的**纯数据部分**（构造报告文本用的）。
 *
 * 与 [DiagLog] 的分工：
 * - 本类只知道「怎么把一条条记录拼成一份可读报告」，不碰文件、不碰单例；
 * - [DiagLog] 负责持有缓冲区、判断该不该记。
 *
 * 拆开的原因：拼报告是纯逻辑，可以单测；单例带静态状态，测起来要清理。
 */
object DiagReport {

    /**
     * 设备与运行环境信息。
     *
     * **只采集定位问题必需、且不含个人身份的部分**：
     * - 手机型号 / 厂商 / 系统版本 / 架构 / 语言 / 堆上限 / 应用版本
     *
     * 明确不采集：`ANDROID_ID`（设备唯一标识）、`getSerial()`（需电话权限）、
     * 运营商、账号、位置。这些都属于个人身份或受权限保护的信息。
     */
    fun environment(ctx: Context, appVersion: String, versionCode: Long): List<Pair<String, String>> {
        val runtime = Runtime.getRuntime()
        return listOf(
            "应用版本" to "$appVersion ($versionCode)",
            "包名" to ctx.packageName,
            "手机型号" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "品牌" to Build.BRAND,
            "设备代号" to Build.DEVICE,
            "系统版本" to "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "系统构建" to Build.DISPLAY.orEmpty(),
            "CPU 架构" to Build.SUPPORTED_ABIS.joinToString(", "),
            "语言" to Locale.getDefault().toString(),
            "堆上限" to "${runtime.maxMemory() / 1024 / 1024} MB",
            "时区" to java.util.TimeZone.getDefault().id,
        )
    }

    /** 从 `Context` 取版本号后再采集，省得每个调用点自己取。 */
    fun environment(ctx: Context): List<Pair<String, String>> {
        val name = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
        }.getOrDefault("?")
        // longVersionCode 是 API 28 才有的；minSdk 是 26，必须先判版本。
        // 只靠 runCatching 不够：NoSuchMethodError 属于 Error 而非 Exception，
        // 在部分 ROM 上会直接穿透出去（诊断日志不该成为崩溃源）。
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
            }.getOrDefault(0L)
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode.toLong()
            }.getOrDefault(0L)
        }
        return environment(ctx, name, code)
    }

    /**
     * 会话快照正文。
     *
     * 与完整报告的区别：**只有事件行**，不带环境信息与格式装饰。
     * 原因：环境信息在导出时会重新采集（那时的版本才准），
     * 快照只负责把「事件链」原样带到下一个进程，体积也必须小。
     */
    fun buildSession(entries: List<DiagLog.Entry>): String = DiagSessionCodec.encode(entries)

    private val ts: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            .withZone(ZoneId.systemDefault())

    fun formatTime(millis: Long): String = ts.format(Instant.ofEpochMilli(millis))

    /**
     * 把「最近日志 + 设备信息 + 用户建议」拼成一份报告。
     *
     * @param entries 最近记录的事件（已脱敏）
     * @param env 设备环境
     * @param userNote 用户填写的建议/问题描述（会脱敏）
     * @param crash 若是崩溃触发，这里是崩溃信息
     */
    fun build(
        entries: List<DiagLog.Entry>,
        env: List<Pair<String, String>>,
        userNote: String,
        crash: DiagLog.CrashInfo? = null
    ): String = buildString {
        appendLine("课隙 · 日志与建议")
        appendLine("=".repeat(48))
        appendLine()

        appendLine("【环境】")
        env.forEach { (k, v) -> appendLine("  $k: ${LogSanitizer.sanitize(v)}") }
        appendLine()

        if (crash != null) {
            appendLine("【崩溃】")
            appendLine("  时间: ${formatTime(crash.at)}")
            appendLine("  类型: ${crash.type}")
            appendLine("  消息: ${LogSanitizer.sanitize(crash.message)}")
            if (crash.stack.isNotBlank()) {
                appendLine("  堆栈:")
                // 堆栈里可能带文件路径，逐行脱敏
                crash.stack.lineSequence().take(60).forEach {
                    appendLine("    ${LogSanitizer.sanitize(it)}")
                }
            }
            appendLine()
        }

        appendLine("【用户建议】")
        if (userNote.isBlank()) {
            appendLine("  （未填写）")
        } else {
            userNote.lineSequence().forEach { appendLine("  ${LogSanitizer.sanitize(it)}") }
        }
        appendLine()

        appendLine("【最近事件】共 ${entries.size} 条（旧 → 新）")
        if (entries.isEmpty()) {
            appendLine("  （无记录）")
        } else {
            entries.forEach { appendLine("  ${it.render()}") }
        }
        appendLine()

        appendLine("---")
        appendLine("本文件由「日志与建议」导出，仅含运行事件与环境信息，不含账号、位置、联系人等个人数据。")
    }
}