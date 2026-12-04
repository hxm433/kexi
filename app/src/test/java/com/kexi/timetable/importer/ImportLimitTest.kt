package com.kexi.timetable.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导入体积上限按文件类型分档。
 *
 * 起因是实测：一份带校徽和截图的教务 xlsx 有 23MB，被统一的 2MB 文本上限拦下，
 * 提示「请拆分后再导入」——而这份表根本没法拆，用户拿到这句话只能放弃。
 * 课表数据本身在 xl/worksheets 下那几个 sheet XML 里只有几十 KB，包大是因为嵌图。
 *
 * 这些测试守住的是「判类型只看文件头」这件事：
 * 一旦有人把 `limitFor` 改成看扩展名或看大小，下面几条就会立刻失败。
 */
class ImportLimitTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun `zip 家族给到 40MB 上限`() {
        // PK\x03\x04 —— docx / xlsx 的共同文件头
        val limit = ImportRepository.limitFor(bytes(0x50, 0x4B, 0x03, 0x04))
        assertEquals(ImportRepository.MAX_ZIP_BYTES, limit)
        assertTrue("ZIP 上限必须显著大于文本上限", limit > ImportRepository.MAX_BYTES * 4)
    }

    @Test
    fun `PDF 与图片给到二进制上限`() {
        assertEquals(
            ImportRepository.MAX_BINARY_BYTES,
            ImportRepository.limitFor(bytes(0x25, 0x50, 0x44, 0x46))   // %PDF
        )
        assertEquals(
            ImportRepository.MAX_BINARY_BYTES,
            ImportRepository.limitFor(bytes(0xFF, 0xD8, 0xFF, 0xE0))   // JPEG
        )
        assertEquals(
            ImportRepository.MAX_BINARY_BYTES,
            ImportRepository.limitFor(bytes(0x89, 0x50, 0x4E, 0x47))   // PNG
        )
    }

    @Test
    fun `纯文本仍然是 2MB`() {
        // 「节」的 UTF-8 前两字节，不是任何二进制魔数
        assertEquals(
            ImportRepository.MAX_BYTES,
            ImportRepository.limitFor("节次,星期一".toByteArray())
        )
        // 空文件与短文件不能崩，也不能误判成大文件
        assertEquals(ImportRepository.MAX_BYTES, ImportRepository.limitFor(ByteArray(0)))
        assertEquals(ImportRepository.MAX_BYTES, ImportRepository.limitFor(bytes(0x50)))
    }

    /** 文件头只读了 1 字节时不能把 `PK` 误判成 zip，也不能抛越界。 */
    @Test
    fun `只有一字节 P 时不判为 zip`() {
        assertEquals(
            ImportRepository.MAX_BYTES,
            ImportRepository.limitFor(bytes(0x50))
        )
    }
}