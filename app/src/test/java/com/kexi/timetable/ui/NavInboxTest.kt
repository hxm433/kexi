package com.kexi.timetable.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 跳转收件箱的行为契约。
 *
 * 这层是「通知点击」与「Compose 界面状态」之间唯一的桥。
 * 它出错的表现都很隐蔽：
 *  - 取件后没清空 → 每次重组都重新打开详情，用户关不掉弹层；
 *  - version 不自增 → App 已在前台时点了通知没反应（onNewIntent 不重建组合）；
 *  - 非法 id 也入队 → 弹出一个查不到数据的空详情。
 */
class NavInboxTest {

    @Test
    fun `课程跳转_取走即清空`() {
        NavInbox.openCourse(42L, 3)
        assertEquals(42L to 3, NavInbox.consumeCourse())
        // 第二次必须取不到，否则详情会被反复打开
        assertNull("取走后再取应为 null", NavInbox.consumeCourse())
    }

    @Test
    fun `非法课程 id 不入队`() {
        // 通知 extras 可能被伪造或已失效，0 / 负数都不该产生跳转
        NavInbox.openCourse(0L, 1)
        assertNull("id=0 不应入队", NavInbox.consumeCourse())
        NavInbox.openCourse(-5L, 1)
        assertNull("负 id 不应入队", NavInbox.consumeCourse())
    }

    @Test
    fun `星期越界被夹到 1 到 7`() {
        // 外部 Intent 传什么都有可能，夹住避免 detailDay 落到无意义的列
        NavInbox.openCourse(1L, 99)
        assertEquals("超过 7 夹到 7", 1L to 7, NavInbox.consumeCourse())
        NavInbox.openCourse(1L, 0)
        assertEquals("小于 1 夹到 1", 1L to 1, NavInbox.consumeCourse())
    }

    @Test
    fun `每次入队都自增 version`() {
        val before = NavInbox.version
        NavInbox.openCourse(9L, 2)
        val afterCourse = NavInbox.version
        assertTrue("课程跳转必须自增 version（前台时才能触发重组）", afterCourse > before)

        NavInbox.consumeCourse()
    }

}