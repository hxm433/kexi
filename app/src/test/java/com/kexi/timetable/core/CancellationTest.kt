package com.kexi.timetable.core

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException as KCancellationException

/**
 * `runCatching` 会吞掉协程取消信号 —— 这不是猜测，用测试固定下来。
 *
 * 背景：本项目有 65 处 `runCatching`，其中 38 处在 suspend 上下文或包含挂起调用。
 * Kotlin 的 `runCatching` 捕获 `Throwable`，因此 `CancellationException` 也被吞掉。
 *
 * 后果（以 `OcrEngine.recognizeBitmap` 为例）：
 *  - 用户退出导入界面 → `viewModelScope` 取消 → `delay(2500)` 抛 `CancellationException`
 *  - 被 `runCatching` 吞掉 → 循环继续 → 再跑 12 次识别
 *  - 最终抛出 `IllegalStateException("识别模型还在下载")` —— **错误信息与真实原因完全无关**
 *  - 调用方的 `onFailure` 把这个错误展示给用户
 *
 * 这个测试**故意不复现崩溃**（那样会让测试进程挂掉），只证明「取消信号确实被吞」这一事实，
 * 以及「修复后的写法确实保留取消信号」。
 */
class CancellationTest {

    /** 证明问题存在：标准 `runCatching` 吞掉 `CancellationException`。 */
    @Test
    fun `runCatching 会吞掉取消信号`() {
        val swallowed = runCatching { throw CancellationException("用户取消了") }

        assertTrue("runCatching 应该把取消当成普通失败吞掉（这正是缺陷）", swallowed.isFailure)
        assertTrue(
            "被吞掉的是 CancellationException —— 调用方无法区分「取消」与「真失败」",
            swallowed.exceptionOrNull() is CancellationException
        )
    }

    /** 修复后的写法：取消必须原样抛出。 */
    @Test
    fun `catchingCancellable 保留取消信号`() {
        try {
            catchingCancellable { throw CancellationException("用户取消了") }
            fail("取消异常必须穿透，不能被当成普通失败")
        } catch (e: CancellationException) {
            assertEquals("用户取消了", e.message)
        }
    }

    /** 普通异常仍然被捕获并返回 failure —— 与 `runCatching` 语义一致。 */
    @Test
    fun `catchingCancellable 仍捕获普通异常`() {
        val r = catchingCancellable { throw IllegalStateException("磁盘满") }
        assertTrue(r.isFailure)
        assertEquals("磁盘满", r.exceptionOrNull()?.message)
    }

    /** 成功路径不受影响。 */
    @Test
    fun `catchingCancellable 成功时返回 value`() {
        val r = catchingCancellable { 42 }
        assertEquals(42, r.getOrNull())
        assertTrue(r.isSuccess)
    }

    /**
     * 取消的**子类**也要穿透。
     *
     * `kotlinx.coroutines.CancellationException` 是 `java.util.concurrent.CancellationException` 的
     * typealias，但协程内部有时抛 `JobCancellationException`（internal 子类）。
     * 用 `is CancellationException` 判断能覆盖全部子类。
     */
    @Test
    fun `取消的子类同样穿透`() {
        class MyCancel : CancellationException("自定义取消")
        try {
            catchingCancellable { throw MyCancel() }
            fail("子类也必须穿透")
        } catch (e: MyCancel) {
            assertEquals("自定义取消", e.message)
        }
    }

    /**
     * 说明为什么不能简单用 `runCatching { }.onFailure { if (it is CancellationException) throw it }`：
     * 那样写**能**恢复取消，但 65 处都要重复这三行，且漏一处就退回原状。
     * 本测试锁定统一入口的存在意义。
     */
    @Test
    fun `统一入口可被内联使用且不改变返回值类型`() {
        val ok: Result<Int> = catchingCancellable { 1 + 1 }
        val bad: Result<Int> = catchingCancellable { error("x") }
        assertEquals(2, ok.getOrNull())
        assertTrue(bad.isFailure)
    }
}