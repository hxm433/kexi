package com.kexi.timetable.ui

import androidx.compose.runtime.mutableIntStateOf

/**
 * 跳转收件箱：通知点进来时，要打开哪一屏。
 *
 * ## 为什么需要独立一层
 *
 * 通知点击是**从应用外面发起**的 Intent。它们到达 MainActivity 时，
 * 拿到的只是 `Intent` 里的一个 courseId，而「打开课程详情」这个动作属于 Compose
 * 的状态（`RootScreen` 里的 `detailId`）。中间缺一层把「外部 Intent」转成
 * 「组合内可观察的状态」，于是就会走成「打开了 App，但停在首页」。
 *
 * 与 [com.kexi.timetable.importer.ShareInbox] 同构：
 *  - volatile 字段存待处理意图；
 *  - version 计数器让「App 已在前台」时也能触发重组
 *    （`onNewIntent` 不会重跑 `LaunchedEffect(Unit)`）。
 *
 * ## 为什么不是单例持有 Activity
 *
 * 这里只存纯数据（Long / Int），不存 Context。进程被回收时的意图丢失是可接受的：
 * 通知本身有 PendingIntent，用户可以再点一次。
 */
object NavInbox {

    /** 要打开的课程 id。null 表示没有待处理跳转。 */
    @Volatile
    var pendingCourseId: Long? = null
        private set

    /** 该课程要定位到哪一天（1..7），用于详情页显示「周几的这次课」。 */
    @Volatile
    var pendingDayOfWeek: Int = 1
        private set

    /** 每来一次新跳转 +1，界面读它来重新取件。 */
    private val _version = mutableIntStateOf(0)
    val version: Int get() = _version.intValue

    /** 通知点击：打开某门课的详情。 */
    fun openCourse(courseId: Long, dayOfWeek: Int) {
        if (courseId <= 0L) return
        pendingCourseId = courseId
        pendingDayOfWeek = dayOfWeek.coerceIn(1, 7)
        _version.intValue++
    }

    /** 取走课程跳转（取完即清，避免重复打开）。 */
    fun consumeCourse(): Pair<Long, Int>? {
        val id = pendingCourseId ?: return null
        pendingCourseId = null
        return id to pendingDayOfWeek
    }

}