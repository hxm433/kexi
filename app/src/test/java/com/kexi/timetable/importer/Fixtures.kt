package com.kexi.timetable.importer

import java.io.File

/**
 * 测试用的样本读取。
 *
 * 样本放在 **debug 源集**（`src/debug/assets/fixtures`）：同一份文件既用于人工回归
 * （debug 包里的 adb 广播），也用于这里的单测。release 包不再带这 23 份样本（285KB + 两张图片）。
 */
object Fixtures {

    private val dir: File = sequenceOf(
        "src/debug/assets/fixtures",
        "app/src/debug/assets/fixtures",
        "../app/src/debug/assets/fixtures",
        // 兼容旧位置（历史分支里还在 main 下）
        "src/main/assets/fixtures",
        "app/src/main/assets/fixtures"
    ).map { File(it) }.firstOrNull { it.isDirectory }
        ?: error("找不到 assets/fixtures（工作目录=${File(".").absolutePath}）")

    fun bytes(name: String): ByteArray = File(dir, name).readBytes()

    fun text(name: String): String = File(dir, name).readText()

    fun exists(name: String): Boolean = File(dir, name).exists()

    fun names(): List<String> = dir.listFiles()?.map { it.name }?.sorted() ?: emptyList()
}
