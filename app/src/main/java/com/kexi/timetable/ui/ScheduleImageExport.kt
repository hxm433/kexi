package com.kexi.timetable.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.File
import java.io.FileOutputStream
import com.kexi.timetable.domain.model.SectionScheme
import com.kexi.timetable.domain.schedule.CourseWithSlots
import com.kexi.timetable.ui.theme.courseColorArgb
import com.kexi.timetable.domain.time.WeekDayNames

/**
 * 课表长图。
 *
 * 学生最常干的事就是「截图发群里」——系统截图会带上状态栏、导航栏、还可能被裁掉边角，
 * 所以这里直接画一张干净的图：固定宽度 1080，高度按节次数算。
 *
 * 只画当前周有课的块，颜色跟随课程（自定义色优先）。
 */
object ScheduleImageExport {

    private const val W = 1080
    private const val HEADER = 200
    private const val FOOTER = 110
    private const val TIME_COL = 96
    private const val ROW_H = 108
    private const val PAD = 28

    /** 课名字号；放不下时 [fitName] 会临时缩小 */
    private const val NAME_SIZE = 24f

    private val dayNames = WeekDayNames.FULL

    /**
     * @param week 要导出的周次（只画这周有课的）
     */
    fun render(
        title: String,
        subtitle: String,
        week: Int,
        scheme: SectionScheme,
        courses: List<CourseWithSlots>,
        dark: Boolean = false
    ): Bitmap {
        val sections = scheme.effectiveSlots().filter { it.kind == 0 }.sortedBy { it.idx }
        val rowCount = (sections.maxOfOrNull { it.idx } ?: 12).coerceIn(4, 20)
        val height = HEADER + rowCount * ROW_H + FOOTER

        val bmp = Bitmap.createBitmap(W, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(if (dark) 0xFF14121C.toInt() else 0xFFF6F5FB.toInt())

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFF1C1A26.toInt() else Color.WHITE
        }
        c.drawRoundRect(
            RectF(PAD.toFloat(), PAD.toFloat(), W - PAD.toFloat(), height - PAD.toFloat()),
            32f, 32f, bg
        )

        // ── 头部 ──
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFFF2F0F8.toInt() else 0xFF1B1926.toInt()
            textSize = 46f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFF9C97B0.toInt() else 0xFF6E6A82.toInt()
            textSize = 28f
        }
        c.drawText(title, PAD + 36f, PAD + 76f, titlePaint)
        c.drawText(subtitle, PAD + 36f, PAD + 120f, subPaint)

        val gridTop = HEADER.toFloat()
        val gridLeft = (PAD + TIME_COL).toFloat()
        val colW = (W - PAD * 2 - TIME_COL) / 7f

        // ── 星期表头 ──
        val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFFB8B3CC.toInt() else 0xFF5C5870.toInt()
            textSize = 26f
            textAlign = Paint.Align.CENTER
        }
        dayNames.forEachIndexed { i, name ->
            c.drawText(name, gridLeft + colW * i + colW / 2, gridTop - 14f, headPaint)
        }

        // ── 网格线 ──
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0x22FFFFFF else 0x14000000
            strokeWidth = 1.5f
        }
        for (r in 0..rowCount) {
            val y = gridTop + r * ROW_H
            c.drawLine(gridLeft, y, W - PAD.toFloat(), y, line)
        }
        for (i in 0..7) {
            val x = gridLeft + colW * i
            c.drawLine(x, gridTop, x, gridTop + rowCount * ROW_H, line)
        }

        // ── 时间列 ──
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFF8B86A0.toInt() else 0xFF8A8699.toInt()
            textSize = 20f
            textAlign = Paint.Align.RIGHT
        }
        sections.forEach { sl ->
            val y = gridTop + (sl.idx - 1) * ROW_H
            c.drawText("${sl.idx}", PAD + 56f, y + 34f, timePaint)
            c.drawText(fmt(sl.startMinute), PAD + 56f, y + 62f, timePaint)
            c.drawText(fmt(sl.endMinute), PAD + 56f, y + 86f, timePaint)
        }

        // ── 课程块 ──
        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val roomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE6FFFFFF.toInt()
            textSize = 19f
        }

        courses.forEach { cw ->
            val hit = cw.slots.filter { week in it.mask }
            if (hit.isEmpty()) return@forEach
            val argb = if (cw.course.colorArgb != 0) cw.course.colorArgb
            else courseColorArgb(cw.course.category, cw.course.name)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb }

            // 一门课可能在不同星期各有一个时段：逐个星期各画一块，不能只画第一块。
            hit.groupBy { it.dayOfWeek }.forEach { (day, daySlots) ->
                if (day !in 1..7) return@forEach
                val start = daySlots.minOf { it.startSection }
                val end = daySlots.maxOf { it.endSection }

                val left = gridLeft + colW * (day - 1) + 5f
                val top = gridTop + (start - 1) * ROW_H + 5f
                val right = left + colW - 10f
                val bottom = gridTop + end * ROW_H - 5f

                c.drawRoundRect(RectF(left, top, right, bottom), 16f, 16f, fill)

                val maxW = right - left - 20f
                var baseY = top + 34f
                fitName(cw.course.name, maxW, namePaint).forEach { line ->
                    c.drawText(line, left + 12f, baseY, namePaint)
                    baseY += namePaint.textSize + 6f
                }
                val room = daySlots.first().roomOverride ?: cw.course.room
                if (room.isNotBlank() && baseY < bottom - 6f) {
                    drawEllipsized(c, room, left + 12f, baseY + 2f, maxW, roomPaint)
                }
            }
        }

        // ── 底部 ──
        val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFF6E6A82.toInt() else 0xFF9C97B0.toInt()
            textSize = 22f
            textAlign = Paint.Align.CENTER
        }
        c.drawText("由「课隙」生成", W / 2f, height - PAD - 34f, footPaint)

        return bmp
    }

    /**
     * 课名排布：先缩字号 → 再折两行 → 最后才截断。
     *
     * 「计算机网络」「创新创业基础」在 100px 宽的块里一行放不下，之前直接截成
     * 「计算机…」「创新创…」—— 发到群里根本看不出是哪门课，图就废了。
     */
    private fun fitName(text: String, maxW: Float, p: Paint): List<String> {
        p.textSize = NAME_SIZE
        if (p.measureText(text) <= maxW) return listOf(text)

        // ① 缩字号，最多缩到 70%
        val floor = NAME_SIZE * 0.7f
        var size = NAME_SIZE
        while (size > floor) {
            size -= 1f
            p.textSize = size
            if (p.measureText(text) <= maxW) return listOf(text)
        }

        // ② 折两行（中文按字切，不需要分词）
        val first = StringBuilder()
        var i = 0
        while (i < text.length && p.measureText(first.toString() + text[i]) <= maxW) {
            first.append(text[i])
            i++
        }
        if (first.isEmpty()) {
            first.append(text[0])
            i = 1
        }
        val rest = text.substring(i)
        if (rest.isEmpty()) return listOf(first.toString())
        if (p.measureText(rest) <= maxW) return listOf(first.toString(), rest)

        var second = rest
        while (second.length > 1 && p.measureText("$second…") > maxW) second = second.dropLast(1)
        return listOf(first.toString(), "$second…")
    }

    private fun drawEllipsized(c: Canvas, text: String, x: Float, y: Float, maxW: Float, p: Paint) {
        if (p.measureText(text) <= maxW) {
            c.drawText(text, x, y, p)
            return
        }
        var s = text
        while (s.length > 1 && p.measureText("$s…") > maxW) s = s.dropLast(1)
        c.drawText("$s…", x, y, p)
    }

    private fun fmt(minute: Int): String = "%02d:%02d".format(minute / 60, minute % 60)

    /** 存到 cacheDir 并返回 File（配合 FileProvider 分享）。 */
    fun save(context: Context, bitmap: Bitmap): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(dir, "kexi_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }
}
