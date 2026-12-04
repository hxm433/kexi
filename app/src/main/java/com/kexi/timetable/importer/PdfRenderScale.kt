package com.kexi.timetable.importer

/**
 * PDF 页面渲染倍率。
 *
 * 固定倍率在扫描件/大纸型上会连续分配几十 MB：A4 3x 是 4.5M 像素（ARGB_8888 ≈18MB），
 * A3 3x 是 9M（≈36MB）。按总像素封顶，先保证整页能分配，再谈清晰度。
 */
internal object PdfRenderScale {

    fun of(width: Int, height: Int, preferred: Int, maxPixels: Int): Int {
        val base = width.toLong() * height.toLong()
        if (base <= 0L) return preferred.coerceAtLeast(1)
        var scale = preferred.coerceAtLeast(1)
        while (scale > 1 && base * scale * scale > maxPixels) scale--
        return scale
    }
}
