package com.kexi.timetable.core

import kotlin.coroutines.cancellation.CancellationException
import com.kexi.timetable.core.catchingCancellable

/**
 * 与 `runCatching` 等价，但**不吞协程取消信号**。
 *
 * ## 为什么需要它
 *
 * Kotlin 标准库的 `runCatching { }` 捕获 `Throwable` —— 包括 `CancellationException`。
 * 在协程里这是错的：取消不是「失败」，它要求**向上传播**以便协程框架正确收尾。
 * 被吞掉之后，调用方看到的是一个普通 `Result.failure`，于是继续往下跑。
 *
 * 本项目的真实后果（[com.kexi.timetable.importer.OcrEngine.recognizeBitmap]）：
 * ```
 * repeat(12) {
 *     try { return recognizeOnce(bitmap) }
 *     catch (e: Throwable) {
 *         if (!isModelPending(e)) throw e     // 取消被 catchingCancellable 吞掉后走不到这里
 *         delay(2500)
 *     }
 * }
 * throw IllegalStateException("识别模型还在下载（首次使用需联网），请稍后重试")
 * ```
 * 用户退出界面 → 取消 → 12 次 `delay` 全被跳过但循环空转 → 最终抛「模型还在下载」。
 * **错误信息与真实原因毫无关系**，用户看到「请稍后重试」而实际上他刚取消了导入。
 *
 * ## 用法
 *
 * 直接替换 `catchingCancellable`：
 * ```kotlin
 * // 改前
 * catchingCancellable { repo.deleteCourse(id) }.onFailure { toast(it.message) }
 * // 改后
 * catchingCancellable { repo.deleteCourse(id) }.onFailure { toast(it.message) }
 * ```
 *
 * ## 不该用的地方
 *
 * 纯同步、不含任何挂起调用的代码块（例如 `Regex.find`、`BitmapFactory.decode`、
 * `JSONObject` 解析）。那些地方不可能抛出 `CancellationException`，换了只是噪声。
 *
 * ## 实现说明
 *
 * 为什么不用 `runCatching { }.onFailure { if (it is CancellationException) throw it }`：
 * 那样写语义正确，但要在 38 处重复同一段判断，漏一处就退回原状；
 * 而且 `throw` 在 `onFailure`（一个返回 Unit 的 lambda）里属于非局部抛出，
 * 读代码的人很难看出「这里会中断」。
 */
inline fun <T> catchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        // 取消必须原样抛出，且**不能**包装成 Result.failure
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
