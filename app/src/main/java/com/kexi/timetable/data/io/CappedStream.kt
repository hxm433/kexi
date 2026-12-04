package com.kexi.timetable.data.io

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * 有上限的流读取。
 *
 * `InputStream.readBytes()` 会一直读到 EOF：外部 App 通过分享/文件选择器塞进来的
 * 几百 MB 文件会先把进程内存吃光，再谈解析已经晚了。所有外部来源统一走这里。
 */
object CappedStream {

    /** 默认上限 8MB：课表备份再大也到不了这个量级。 */
    const val MAX_EXTERNAL_BYTES = 8 * 1024 * 1024

    fun readBytes(input: InputStream, maxBytes: Int = MAX_EXTERNAL_BYTES): ByteArray {
        require(maxBytes > 0) { "maxBytes 必须大于 0" }
        val limit = describe(maxBytes)
        val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalArgumentException("文件过大（上限 $limit），已拒绝读取")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun describe(bytes: Int): String =
        if (bytes >= 1024 * 1024) "${bytes / (1024 * 1024)}MB" else "${bytes / 1024}KB"
}
