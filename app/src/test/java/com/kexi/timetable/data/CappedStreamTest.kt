package com.kexi.timetable.data

import com.kexi.timetable.data.io.CappedStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * 外部来源的流读取必须封顶。
 *
 * `readBytes()` 读到 EOF 的行为在「用户选错文件 / 恶意 App 分享」时就是内存炸弹；
 * 这里钉住三条：刚好到上限能读完、超 1 字节就拒绝、拒绝信息里带上限。
 */
class CappedStreamTest {

    @Test
    fun `刚好到上限可以完整读出`() {
        val data = ByteArray(4096) { (it % 251).toByte() }
        val out = CappedStream.readBytes(ByteArrayInputStream(data), maxBytes = data.size)
        assertArrayEquals(data, out)
    }

    @Test
    fun `超过上限立刻拒绝`() {
        val data = ByteArray(4097)
        val err = runCatching {
            CappedStream.readBytes(ByteArrayInputStream(data), maxBytes = 4096)
        }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("上限"))
    }

    @Test
    fun `上限小于 1MB 时用 KB 显示`() {
        val err = runCatching {
            CappedStream.readBytes(ByteArrayInputStream(ByteArray(2048)), maxBytes = 1024)
        }.exceptionOrNull()
        assertEquals("文件过大（上限 1KB），已拒绝读取", err!!.message)
    }
}
