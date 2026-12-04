package com.kexi.timetable.importer

/**
 * 导入阶段状态机。
 *
 * ```
 * IDLE ──选文件/粘贴──▶ PARSING ──成功──▶ REVIEW ──确认──▶ DONE ──▶ IDLE
 *                        └──失败──▶ IDLE（带错误文案）
 * ```
 */
enum class ImportPhase { IDLE, PARSING, REVIEW, DONE }

data class ImportUiState(
    val phase: ImportPhase = ImportPhase.IDLE,
    /** 解析结果（REVIEW 阶段有值） */
    val schedule: ParsedSchedule? = null,
    /** 解析失败的原文案 */
    val error: String? = null,
    /** 成功提示（DONE 阶段） */
    val message: String? = null,
    /** 只看存疑 */
    val doubtsOnly: Boolean = false,
    /** 上一次导入的批次，用于「撤销本次导入」 */
    val lastBatchId: Long = 0L,
    /** 当前来源，显示在标题下 */
    val sourceLabel: String = "",
    /**
     * 解析完先算好的时间冲突（与库内课程 / 本批草稿彼此之间）。
     *
     * 以前只有确认时才检查，用户要点了「确认导入」才知道哪几条冲突；
     * 现在校对页直接标出来，还能一键跳过。
     */
    val conflicts: List<ImportConflict> = emptyList()
) {
    val isBusy: Boolean get() = phase == ImportPhase.PARSING
    val isReview: Boolean get() = phase == ImportPhase.REVIEW

    val selectedCount: Int get() = schedule?.drafts?.count { it.selected } ?: 0
    val totalCount: Int get() = schedule?.drafts?.size ?: 0
    /**
     * 课名去重后的门数。
     *
     * 草稿是**按时段**切的（一门课两个时段就是两条），落库时才按课名合并 ——
     * 之前界面直接写「6 门」，实际只建出 3 门课，用户会以为导多了。
     */
    val selectedCourseCount: Int
        get() = schedule?.drafts?.filter { it.selected }?.map { it.name }?.distinct()?.size ?: 0
    val doubtCount: Int
        get() = schedule?.drafts?.count { it.confidence != Confidence.GREEN } ?: 0

    /** 仍然有效的冲突：与库内课程冲突看导入草稿是否勾选，草稿互撞看两边是否都勾选。 */
    val activeConflicts: List<ImportConflict>
        get() {
            val drafts = schedule?.drafts ?: return emptyList()
            return conflicts.filter { c ->
                drafts.getOrNull(c.incomingIndex)?.selected == true &&
                    (c.otherIndex < 0 || drafts.getOrNull(c.otherIndex)?.selected == true)
            }
        }

    /** 需要对用户提示的冲突草稿下标（两边都算）。 */
    val conflictIndices: Set<Int>
        get() = activeConflicts.flatMap { listOf(it.incomingIndex, it.otherIndex) }
            .filter { it >= 0 }
            .toSet()

    val conflictCount: Int get() = conflictIndices.size

    /** 某条草稿的一行冲突提示；没有冲突返回 null。 */
    fun conflictText(index: Int): String? {
        val hit = activeConflicts.firstOrNull { it.incomingIndex == index || it.otherIndex == index }
            ?: return null
        return if (hit.incomingIndex == index) hit.shortMessage()
        else "与本批「${hit.incoming}」时间冲突"
    }

    /** 校对页实际渲染的条目（「只看存疑」时过滤）。 */
    fun visibleIndices(): List<Int> {
        val s = schedule ?: return emptyList()
        return if (doubtsOnly) s.doubts() else s.drafts.indices.toList()
    }
}

/** 来源标识 → 中文标签。 */
fun sourceLabelOf(source: String): String = when (source) {
    ImportRepository.SOURCE_OCR_IMG -> "截图识别"
    ImportRepository.SOURCE_PDF -> "PDF"
    ImportRepository.SOURCE_DOCX -> "Word 文档"
    ImportRepository.SOURCE_XLSX -> "Excel 表格"
    ImportRepository.SOURCE_HTML -> "HTML 文件"
    ImportRepository.SOURCE_ICS -> "日历 ics"
    ImportRepository.SOURCE_CSV -> "CSV"
    ImportRepository.SOURCE_WAKEUP_CSV -> "WakeUp CSV"
    ImportRepository.SOURCE_SHARE_TEXT -> "分享文本"
    ImportRepository.SOURCE_SEMANTIC -> "复制的课表"
    ImportRepository.SOURCE_PASTE -> "粘贴文本"
    else -> "未知来源"
}
