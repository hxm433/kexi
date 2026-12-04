package com.kexi.timetable.importer

import android.graphics.BitmapFactory
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 字节 → 格式识别/路由。
 *
 * 只做「这段字节是什么、该按哪个上限收、怎么解码成文本」这三件事，
 * 不持有课表上下文，也不产生任何解析结果 —— 因此可以被纯 JVM 侧单独验证。
 */
internal object FormatRouter {

    /**
     * 按魔数给出该文件的上限。
     *
     * 只读前 4 字节就够判断——这是唯一能在**读入之前**决定上限的时机，
     * 读进来再检查等于已经把内存吃掉了。
     */
    fun limitFor(head: ByteArray, fallback: Int = ImportRepository.MAX_BYTES): Int {
        fun at(i: Int) = if (i < head.size) head[i].toInt() and 0xFF else -1
        // PK\x03\x04（docx / xlsx）、PK\x05\x06（空包）
        if (at(0) == 0x50 && at(1) == 0x4B) return ImportRepository.MAX_ZIP_BYTES
        if (at(0) == 0x25 && at(1) == 0x50 && at(2) == 0x44 && at(3) == 0x46) {
            return ImportRepository.MAX_BINARY_BYTES          // %PDF
        }
        val isImage = (at(0) == 0xFF && at(1) == 0xD8) ||      // JPEG
            (at(0) == 0x89 && at(1) == 0x50) ||                 // PNG
            (at(0) == 0x47 && at(1) == 0x49) ||                 // GIF
            (at(0) == 0x42 && at(1) == 0x4D)                    // BMP
        if (isImage) return ImportRepository.MAX_BINARY_BYTES
        return fallback
    }

    fun isImage(bytes: ByteArray): Boolean = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        opts.outWidth > 0 && opts.outHeight > 0
    }.getOrDefault(false)

    /**
     * 文本解码：**先 GBK，能解出「课程名称」就用；否则 UTF-8**。
     *
     * 中文 Excel 导出的 CSV 默认就是 GBK，用 UTF-8 读会全是乱码。
     * 这个策略和 WakeUp课程表 一致。
     */
    fun decodeText(bytes: ByteArray): String {
        val gbk = runCatching { String(bytes, charset("GBK")) }.getOrDefault("")
        if (gbk.contains("课程名称") || gbk.contains("星期")) return gbk
        return runCatching { String(bytes, Charsets.UTF_8) }.getOrDefault(gbk)
    }

    fun containsEntry(bytes: ByteArray, name: String): Boolean {
        return runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name == name) return true
                    entry = zip.nextEntry
                }
            }
            false
        }.getOrDefault(false)
    }
}