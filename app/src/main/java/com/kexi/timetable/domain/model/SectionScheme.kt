package com.kexi.timetable.domain.model

/**
 * 节次方案。uniform=true 时只按 firstStartMinute/sectionMinutes/breakMinutes 连排；
 * 否则用 slots 里的自定义时间。
 */
data class SectionScheme(
    val id: Long = 0,
    val name: String,
    val uniform: Boolean = true,
    val firstStartMinute: Int = 8 * 60,
    val sectionMinutes: Int = 45,
    val breakMinutes: Int = 10,
    val slotCount: Int = 12,
    val slots: List<SectionSlot> = emptyList()
) {
    /**
     * 节次列表的缓存。
     *
     * 原来每次 `effectiveSlots()` 都重建一遍列表，而 `OccurrenceBuilder` 对每个时段
     * 都要调 `startMinuteOf` + `endMinuteOf`（各一次全量扫描），渲染一天课表要分配上百个临时对象。
     * 现在是「算一次，之后只读」。
     */
    private val slotCache: List<SectionSlot> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (slots.isNotEmpty()) {
            slots.sortedBy { it.idx }
        } else {
            val out = ArrayList<SectionSlot>(slotCount)
            var cur = firstStartMinute
            for (i in 1..slotCount) {
                out += SectionSlot(i, cur, cur + sectionMinutes)
                cur += sectionMinutes + breakMinutes
            }
            out
        }
    }

    /**
     * 节次号 → 节次对象。
     *
     * 上面只缓存了「列表」，但 `startMinuteOf` / `endMinuteOf` 每次仍然
     * `firstOrNull { it.idx == section }` 线性扫一遍 —— 注释写着「之后只读」，
     * 实际读的还是 O(n) 查找。渲染一张 12 节的表要跑上百次这种扫描。
     * 这里再缓存一个 idx → slot 的映射，查找变成一次哈希。
     */
    private val slotByIdx: Map<Int, SectionSlot> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        slotCache.associateBy { it.idx }
    }

    fun effectiveSlots(): List<SectionSlot> = slotCache

    fun startMinuteOf(section: Int): Int =
        slotByIdx[section]?.startMinute ?: (firstStartMinute + (section - 1) * (sectionMinutes + breakMinutes))

    fun endMinuteOf(section: Int): Int =
        slotByIdx[section]?.endMinute ?: (startMinuteOf(section) + sectionMinutes)

    /**
     * 改某一节的开始 / 结束时间。
     *
     * ## 联动规则（两档，按「改的是哪一头」区分）
     *
     * | 改动 | 后面各节 | 理由 |
     * |---|---|---|
     * | 只改**开始**时间（时长随之变化） | **不动** | 用户只是把这节课挪了个位置，不想牵连全表 |
     * | 改**结束**时间（时长变化） | **整体平移相同分钟数** | 「这节课变长了 10 分钟」意味着后面的课都要晚 10 分钟开始，否则课间被吃掉或重叠 |
     *
     * 平移量 = 新的结束时间 − 旧的结束时间。只看结束时间差，与开始时间怎么变无关，
     * 所以「先改开始、再改结束」和「一次改完」结果一致（顺序无关）。
     *
     * ## 为什么不是「整体重新连排」
     *
     * 曾经有两种极端都被否掉过：
     *  - 「改第 1 节把后面全部按 first+时长+课间重算」→ 手工调过的个别节被覆盖；
     *  - 「完全不联动」→ 改长一节课，后面的课和它重叠，用户得手工改回来。
     *
     * 平移量只作用在受影响的那一段，不动已经调好的相对间隔。
     *
     * ## 两条数据安全规则
     *
     *  1. 时间落在 0:00–24:00 内；
     *  2. 结束必须晚于开始（否则这节课长度为 0）。
     *
     * 节次先后顺序由节号决定、与钟点无关：第 3 节永远画在第 3 行，
     * 哪怕它的时间比第 2 节早。冲突判定只看「天 + 节次」，不受影响。
     *
     * 改完方案变成「非统一节次」（`uniform = false` + 显式 slots），
     * 否则 `effectiveSlots()` 会用标量重算，把这次编辑覆盖掉。
     */
    fun withSlotTime(
        targetIdx: Int,
        newStart: Int? = null,
        newEnd: Int? = null,
        /**
         * 本组最后一节的节号；`null` = 不限（整表连排时的旧行为）。
         *
         * 传入后，平移**只在本组内**发生：改上午第 4 节的结束时间，
         * 只影响上午剩余的节次，不会把下午、晚上一起推走。
         * 用户明确要求「课程时间顺延只在各自的时间段」。
         */
        groupLastIdx: Int? = null
    ): SectionScheme {
        val base = effectiveSlots().toMutableList()
        val pos = base.indexOfFirst {
            it.idx == targetIdx && it.kind == SectionSlot.KIND_SECTION
        }
        if (pos < 0) return this
        val cur = base[pos]

        val start = (newStart ?: cur.startMinute).coerceIn(0, 24 * 60 - 1)
        val end = (newEnd ?: cur.endMinute).coerceIn(start + 1, 24 * 60)
        base[pos] = cur.copy(startMinute = start, endMinute = end)

        // 只有「结束时间变了」才平移后面。开始时间单独变化表示「这节挪位置」，不牵连后面。
        val delta = end - cur.endMinute
        if (delta != 0) {
            // 从被改那节之后开始平移，遇到「不属于本组的课节」就停。
            //
            // BREAK（午休）不算界：它挂在上一节之后，改上一节结束时间时它必须跟着动，
            // 否则午休与上一节之间会凭空出现或吞掉一段空隙。
            for (i in pos + 1 until base.size) {
                val s = base[i]
                if (s.kind == SectionSlot.KIND_SECTION &&
                    groupLastIdx != null && s.idx > groupLastIdx
                ) {
                    break
                }
                val ns = (s.startMinute + delta).coerceIn(0, 24 * 60 - 1)
                val ne = (s.endMinute + delta).coerceIn(ns + 1, 24 * 60)
                base[i] = s.copy(startMinute = ns, endMinute = ne)
            }
        }

        return copy(
            uniform = false,
            slots = base,
            slotCount = base.count { it.kind == SectionSlot.KIND_SECTION }
        )
    }

    /**
     * 改某一时段（上午 / 下午 / 晚上）的**起始时刻**，该段整体平移。
     *
     * ## 与 [withSlotTime] 的区别
     *
     * - [withSlotTime] 改**某一节**的时间，组内后续跟着顺延；
     * - 本方法改**整段起点**，段内每一节的相对间隔（节长 + 课间）保持不变，
     *   相当于把这一段整体搬过去。另外两段完全不动。
     *
     * 用户改「下午开始时间」时，期望的是「下午的课整体改成 13:30 开始」，
     * 而不是「只挪第 5 节然后后面全部重排」—— 后者在用户手工调过某节后会产生错乱。
     *
     * @param group 0=上午 1=下午 2=晚上
     * @param firstIdx 该组第一节的节号（由调用方按 morningCount/afternoonCount 算出）
     * @param newStart 新的起始分钟数
     */
    fun withGroupStart(group: Int, firstIdx: Int, newStart: Int): SectionScheme {
        val secs = effectiveSlots().filter { it.kind == SectionSlot.KIND_SECTION }
        if (secs.isEmpty()) return this
        val target = secs.firstOrNull { it.idx == firstIdx } ?: return this
        val delta = newStart.coerceIn(0, 24 * 60 - 1) - target.startMinute
        if (delta == 0) return this

        // 该组的节号区间：从 firstIdx 到「下一组第一节之前」
        val m = stateMorningCountOf(secs, firstIdx)
        val lastIdx = (firstIdx + m - 1).coerceAtMost(secs.last().idx)

        val base = effectiveSlots().map { sl ->
            if (sl.kind == SectionSlot.KIND_SECTION && sl.idx in firstIdx..lastIdx) {
                val ns = (sl.startMinute + delta).coerceIn(0, 24 * 60 - 1)
                sl.copy(
                    startMinute = ns,
                    endMinute = (sl.endMinute + delta).coerceIn(ns + 1, 24 * 60)
                )
            } else {
                sl
            }
        }
        return copy(uniform = false, slots = base, slotCount = base.count { it.kind == SectionSlot.KIND_SECTION })
    }

    /**
     * 从一个起点节号往后数，同一组有多少节。
     *
     * 判据：与起点节的**时间连续性** —— 相邻两节的间隔不超过「节长 + 3 倍课间」时算同组。
     * 组间隔（午休两小时、晚饭一小时）远超这个阈值，因此能可靠切开。
     *
     * 不用「morningCount/afternoonCount」是因为本方法拿不到设置；
     * 而调用方已经用设置算出了 [firstIdx]，这里只需要确定区间右端。
     */
    private fun stateMorningCountOf(secs: List<SectionSlot>, firstIdx: Int): Int {
        val from = secs.indexOfFirst { it.idx == firstIdx }
        if (from < 0) return 0
        val gapLimit = sectionMinutes + breakMinutes * 3
        var count = 1
        var prevEnd = secs[from].endMinute
        for (i in from + 1 until secs.size) {
            val gap = secs[i].startMinute - prevEnd
            if (gap > gapLimit) break
            count++
            prevEnd = secs[i].endMinute
        }
        return count
    }

    /**
     * 按**明确的节数**分成上午 / 下午 / 晚上，而不是按 12:00、18:00 硬切。
     *
     * 按钟点切有个硬伤：上午加到第五节时这节 12:05 才开始，就被算成「下午」——
     * 用户点「上午 +1」，数字加到下午去，看着像点错了。
     * 现在分组只由 [morningCount] / [afternoonCount] 决定（存在设置里），
     * 改上课时间不会再把课挪到别的时段。
     */
    fun slotsOfGroup(group: Int, morningCount: Int, afternoonCount: Int): List<SectionSlot> {
        val secs = effectiveSlots().filter { it.kind == SectionSlot.KIND_SECTION }
        val m = morningCount.coerceIn(0, secs.size)
        val a = afternoonCount.coerceIn(0, secs.size - m)
        val core = when (group) {
            0 -> secs.take(m)
            1 -> secs.drop(m).take(a)
            else -> secs.drop(m + a)
        }
        if (core.isEmpty()) return core

        // 把相邻的 BREAK（午休、晚自习）一起带上，否则设置页里这个时段整个消失 ——
        // 用户插入午休后只看到「第 4 节」直接跳「第 6 节」，以为插失败或程序把课吃了。
        //
        // 归属规则：BREAK 紧跟在某组**最后一节**之后时，归**后面那一组**（它是后一组的分界行）；
        // 若后面没有组了（末组），则归本组。这样午休只会出现一次，且出现在
        // 「上午 4 节」与「下午 4 节」的交界处。
        val hi = core.last().idx
        val lo = core.first().idx
        val isLastGroup = group >= 2
        // BREAK 的归属：**只归它后面那一组**（作为该组的开头分界行）。
        //
        // BREAK 的 idx 语义是「紧接在第 idx 节之后」，所以判断依据是
        // **它之后的那一节属于哪一组**，即 `idx + 1 in lo..hi`。
        //
        // 不能写成 `idx in lo..hi`：新的编号方案下午休 idx 与前一个课节相同
        // （上午 4 节 + 午休 → 午休 idx = 4），4 既落在上午组 1..4 里、
        // 又满足下午组的 `lo - 1 == 4`，于是午休被两组同时收下、渲染两次。
        //
        // 末组额外带上所有尾随 BREAK（插在最后一节之后的午休没有「后面那组」）。
        val extras = effectiveSlots().filter {
            it.kind != SectionSlot.KIND_SECTION &&
                ((it.idx + 1) in (lo..hi) || (isLastGroup && it.idx >= hi))
        }
        // 排序用 (idx, kind)：课节在前、午休紧跟其后，位置才与时间轴一致。
        return (core + extras).sortedWith(compareBy({ it.idx }, { it.kind }))
    }

    /** 本组内**课节**的数量（BREAK 不算），用于「上午/下午/晚上 N 节」的显示与增减。 */
    fun sectionCountOf(group: Int, morningCount: Int, afternoonCount: Int): Int =
        slotsOfGroup(group, morningCount, afternoonCount)
            .count { it.kind == SectionSlot.KIND_SECTION }

    companion object {
        /** 节次总数下限：再少就连上午/下午都分不开。 */
        const val MIN_TOTAL_SECTIONS = 4

        /** 节次总数上限：超过 20 节，一屏放不下、提醒也排不完。 */
        const val MAX_TOTAL_SECTIONS = 20

        /** 各时段的默认开课时刻：上午 08:00 / 下午 14:00 / 晚上 19:00。 */
        private fun defaultStartOf(group: Int): Int = when (group) {
            0 -> 8 * 60
            1 -> 14 * 60
            else -> 19 * 60
        }

        /**
         * 按「上午 / 下午 / 晚上」三段各自起排，**组间不连排**。
         *
         * ## 为什么不再用「从 08:00 一路连排」
         *
         * 连排的后果是：上午第 4 节 10:45–11:30，第 5 节紧接 11:40 开始 ——
         * 下午的第一节课被排在上午，中间没有午休。用户看到的是
         * 「下午 5/6/7/8 节 11:40、12:35、13:30、14:25」，与真实作息完全不符。
         *
         * 现在每组从自己的固定起点开始（8:00 / 14:00 / 19:00），
         * 组与组之间天然空出午休和晚餐时间 —— 这才是「上午、下午、晚上分开」。
         *
         * ## 午休为什么不写成 BREAK
         *
         * 间隔已经由时间跳跃表达了（11:30 结束 → 14:00 开始），
         * 不需要再往节次序列里塞一个 BREAK 行去「占一格」。
         * 用户明确要求「午休不能占据课程、不能单开一格，只是告诉你有午休而已」，
         * 所以默认方案里没有 BREAK；需要显式标注时用户可以手动插入。
         *
         * @return 显式 slots 的方案（uniform=false），节号 1..N 连续
         */
        fun grouped(
            morningCount: Int = 4,
            afternoonCount: Int = 4,
            eveningCount: Int = 4,
            sectionMinutes: Int = 45,
            breakMinutes: Int = 10,
            /**
             * 三段各自的起始时刻。来自 Settings（用户可改），**不是**硬编码常量。
             * 默认 08:00 / 14:00 / 19:00 只是「用户没改过」时的取值。
             */
            morningStart: Int = 8 * 60,
            afternoonStart: Int = 14 * 60,
            eveningStart: Int = 19 * 60
        ): SectionScheme {
            val m = morningCount.coerceIn(0, MAX_TOTAL_SECTIONS)
            val a = afternoonCount.coerceIn(0, MAX_TOTAL_SECTIONS - m)
            val e = eveningCount.coerceIn(0, MAX_TOTAL_SECTIONS - m - a)
            val total = (m + a + e).coerceAtLeast(1)

            val slots = ArrayList<SectionSlot>(total)
            var idx = 0
            // 每组：从该组起点连排，组结束就跳到下一组起点。
            val starts = intArrayOf(morningStart, afternoonStart, eveningStart)
            listOf(0 to m, 1 to a, 2 to e).forEach { (group, count) ->
                var cur = starts[group].coerceIn(0, 24 * 60 - 1)
                repeat(count) {
                    idx += 1
                    val end = (cur + sectionMinutes).coerceAtMost(24 * 60)
                    slots += SectionSlot(idx, cur, end)
                    cur = (end + breakMinutes).coerceAtMost(24 * 60)
                }
            }
            return SectionScheme(
                name = "默认作息",
                uniform = false,
                slots = slots,
                slotCount = slots.size,
                sectionMinutes = sectionMinutes,
                breakMinutes = breakMinutes,
                firstStartMinute = morningStart.coerceIn(0, 24 * 60 - 1)
            )
        }
    }


    /**
     * 改某个时段（上午 / 下午 / 晚上）的节数。
     *
     * 位置由 [morningCount] / [afternoonCount] 算出来：加就插在这一组末尾，
     * 后面的整体顺延；减就删这一组最后一节，后面的整体前移。
     */
    fun withGroupCount(
        morningCount: Int,
        afternoonCount: Int,
        group: Int,
        target: Int,
        gap: Int = 10
    ): SectionScheme {
        val base = effectiveSlots()
            .filter { it.kind == SectionSlot.KIND_SECTION }
            .toMutableList()
        if (base.isEmpty()) return this

        val m = morningCount.coerceIn(0, base.size)
        val a = afternoonCount.coerceIn(0, base.size - m)
        val from = when (group) { 0 -> 0; 1 -> m; else -> m + a }
        val to = when (group) { 0 -> m; 1 -> m + a; else -> base.size }
        val current = to - from
        // 上限必须与 `withSlotCount` 的 `coerceIn(4, 20)` 一致（都是「总节数上限」）。
        // 原来这里硬编码 10（已改为 MAX_TOTAL_SECTIONS）：一组加到 10 节后再点「+」，
        // 当时 delta=0 直接 return this，
        // 而调用方（SettingsScreen:532）**仍会**执行 `vm.setMorningCount(mCount + 1)` ——
        // 于是设置里的分组边界被改到 11，而方案里实际只有 10 节：
        // 上午显示「11」却只列出 10 行，下午的起点整体后移一格，晚上被吃掉一节。
        val delta = target.coerceIn(0, MAX_TOTAL_SECTIONS) - current
        if (delta == 0) return this

        var insertAt = to
        if (delta > 0) {
            repeat(delta) {
                val prev = base.getOrNull(insertAt - 1)
                val dur = prev?.let { it.endMinute - it.startMinute } ?: sectionMinutes
                val start = prev?.let { it.endMinute + gap } ?: defaultStartOf(group)
                if (start + dur > 24 * 60) return this
                base.add(insertAt, SectionSlot(idx = 0, startMinute = start, endMinute = start + dur))
                insertAt++
                var prevEnd = start + dur
                for (i in insertAt until base.size) {
                    val sl = base[i]
                    val len = sl.endMinute - sl.startMinute
                    val st = maxOf(sl.startMinute, prevEnd + gap).coerceAtMost((24 * 60 - len).coerceAtLeast(0))
                    base[i] = sl.copy(startMinute = st, endMinute = st + len)
                    prevEnd = st + len
                }
            }
        } else {
            repeat(-delta) {
                if (insertAt <= 0) return@repeat
                val pos = insertAt - 1
                val removed = base.removeAt(pos)
                insertAt = pos
                val shrink = removed.endMinute - removed.startMinute + gap
                for (i in pos until base.size) {
                    val sl = base[i]
                    val st = (sl.startMinute - shrink).coerceAtLeast(0)
                    base[i] = sl.copy(startMinute = st, endMinute = st + (sl.endMinute - sl.startMinute))
                }
            }
        }

        val renumbered = base.mapIndexed { i, sl -> sl.copy(idx = i + 1) }

        // **必须把 BREAK 合并回来**。
        //
        // 上面 `base` 只装了课节（`filter { KIND_SECTION }`），增删节也只在课节列表上做。
        // 原来直接 `copy(slots = renumbered)`，等于把午休/晚自习整行删掉 ——
        // 用户插过午休后再点「上午 ＋」，午休就没了，而且没有任何提示。
        //
        // 合并策略：按「原本 BREAK 紧跟在哪个课节之后」还原位置。
        // 由于增删节会改变后续课节的 idx，无法用原 idx 直接对位，
        // 这里改用**时间顺序**插入：BREAK 的 startMinute 落在哪个课节区间就插到其后。
        val breakSlots = effectiveSlots()
            .filter { it.kind != SectionSlot.KIND_SECTION }
            .sortedBy { it.startMinute }

        val merged = ArrayList<SectionSlot>(renumbered.size + breakSlots.size)
        merged.addAll(renumbered)
        for (brk in breakSlots) {
            // 找最后一个 startMinute 早于该 BREAK 的课节，插在它后面
            val pos = merged.indexOfLast {
                it.kind == SectionSlot.KIND_SECTION && it.startMinute < brk.startMinute
            }
            merged.add(pos + 1, brk)
        }
        val finalSlots = merged.mapIndexed { i, sl -> sl.copy(idx = i + 1) }

        return copy(
            uniform = false,
            slots = finalSlots,
            slotCount = finalSlots.count { it.kind == SectionSlot.KIND_SECTION }
        )
    }

    /**
     * 增删节数：加就按最后一节的长度和间隔往后排，减就从末尾删。
     *
     * **已知限制（未修）**：连续往后排到 24:00 就停（`return@repeat`），
     * 但函数仍返回 `copy(...)` —— 于是「要加到 20 节」实际可能只加到 17 节，
     * 且调用方拿到的返回值看不出少了。默认作息 45+10 从 08:00 起，物理上限约 17 节，
     * 与 [MAX_TOTAL_SECTIONS] = 20 并不一致。
     * 当前**主源码零调用**（只有 [withGroupCount] 在用，它按组独立起点排、20 可达），
     * 所以未触发。若将来启用，需改为「返回实际达成的节数」或提前拒绝。
     */
    fun withSlotCount(n: Int, minGap: Int = 5): SectionScheme {
        val target = n.coerceIn(MIN_TOTAL_SECTIONS, MAX_TOTAL_SECTIONS)
        val base = effectiveSlots().toMutableList()
        val sections = base.count { it.kind == SectionSlot.KIND_SECTION }
        if (target == sections) return this
        if (target > sections) {
            val last = base.lastOrNull { it.kind == SectionSlot.KIND_SECTION }
            val len = last?.let { it.endMinute - it.startMinute } ?: sectionMinutes
            var cur = (last?.endMinute ?: (firstStartMinute + sections * (sectionMinutes + breakMinutes))) + minGap
            var idx = (base.maxOfOrNull { it.idx } ?: 0)
            repeat(target - sections) {
                idx += 1
                if (cur + len > 24 * 60) return@repeat
                base += SectionSlot(idx = idx, startMinute = cur, endMinute = cur + len)
                cur += len + minGap
            }
        } else {
            var toRemove = sections - target
            while (toRemove > 0 && base.isNotEmpty()) {
                val i = base.indexOfLast { it.kind == SectionSlot.KIND_SECTION }
                if (i < 0) break
                base.removeAt(i)
                toRemove--
            }
        }
        return copy(
            uniform = false,
            slots = base,
            slotCount = base.count { it.kind == SectionSlot.KIND_SECTION }
        )
    }
}