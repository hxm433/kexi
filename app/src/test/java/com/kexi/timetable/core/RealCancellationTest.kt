package com.kexi.timetable.core

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RealCancellationTest {
    @Test
    fun `真实协程取消会被 catchingCancellable 穿透`() = runBlocking {
        var reachedAfterCancel = false
        val job = launch {
            try {
                catchingCancellable {
                    delay(10_000)   // 长挂起，等取消
                    "never"
                }
                reachedAfterCancel = true     // 修复正确时不该到这里
            } catch (e: CancellationException) {
                // 期望走这里
            }
        }
        delay(50)
        job.cancelAndJoin()
        assertFalse("取消后不应继续执行 catchingCancellable 之后的行", reachedAfterCancel)
    }

    @Test
    fun `runCatching 会继续执行并最终抛错`() = runBlocking {
        var continued = false
        val job = launch {
            val r = runCatching { delay(10_000) }
            continued = r.isFailure      // 原实现：吞掉后继续
        }
        delay(50)
        job.cancelAndJoin()
        assertTrue("原实现会吞掉取消并继续（这正是缺陷）", continued)
    }
}
