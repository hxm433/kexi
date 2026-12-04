package com.kexi.timetable.importer

/**
 * 字段分 → 置信度的唯一来源。
 *
 * 黄线阈值、由字段分推导置信度的语义、多条判定各自得出的置信度如何合并，
 * 都只在这里定义一次；`CourseDraft.deriveConfidence`、`DraftValidator` 与校对页
 * 都必须引用这里的常量与函数，避免阈值各处漂移。
 */
object DraftScoring {

    /** 低于此分视为「这一项不能直接信」，整条草稿降级为 YELLOW。 */
    const val YELLOW_LINE = 0.6f

    /** 课名空 → RED；字段分为空 → GREEN（未接入字段分，不降级）；任一字段低于黄线 → YELLOW。 */
    fun fromScores(name: String, fieldScores: Map<DraftField, FieldScore>): Confidence {
        if (name.isBlank()) return Confidence.RED
        if (fieldScores.isEmpty()) return Confidence.GREEN
        return if (fieldScores.values.any { it.score < YELLOW_LINE }) Confidence.YELLOW else Confidence.GREEN
    }

    /** 取更严重的一方：RED > YELLOW > GREEN。 */
    fun moreSevere(a: Confidence, b: Confidence): Confidence =
        if (rank(a) >= rank(b)) a else b

    /** 字段分为空时保持 [base]，否则与由字段分推导的结果取更严重者。 */
    fun combine(
        base: Confidence,
        name: String,
        fieldScores: Map<DraftField, FieldScore>
    ): Confidence = if (fieldScores.isEmpty()) base else moreSevere(base, fromScores(name, fieldScores))

    private fun rank(c: Confidence): Int = when (c) {
        Confidence.RED -> 2
        Confidence.YELLOW -> 1
        Confidence.GREEN -> 0
    }
}