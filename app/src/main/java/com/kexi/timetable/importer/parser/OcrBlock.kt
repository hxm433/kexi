package com.kexi.timetable.importer.parser

/**
 * 一块 OCR 文本 + 包围盒。
 *
 * 坐标是「左上 / 右下」，后续重建表格全靠它：y 聚行、x 排列。
 */
data class OcrBlock(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val width: Int get() = (right - left).coerceAtLeast(1)
}
