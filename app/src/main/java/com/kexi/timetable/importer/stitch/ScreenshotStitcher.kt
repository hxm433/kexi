package com.kexi.timetable.importer.stitch

/**
 * 逐行签名：means = 每行降采样后的灰度均值(0..255)，hashes = 每行 dHash（最多 64 bit）。
 */
class RowProfile(val means: ShortArray, val hashes: LongArray) {
    val height: Int get() = means.size
}

/**
 * 截图纵向拼接的重叠估计。
 *
 * 只回答一个问题：「后一张的头部有多少行，正好就是前一张的尾部」。
 * 估计不出来就返回 0 —— **宁可不拼，不可拼错**：拼错会把两张图的内容揉到一起、
 * 识别出来的条目对不上；不拼最多多识别一次，重复条目由结构化合并层去重。
 *
 * 整个文件不依赖 android.graphics：像素以 IntArray 传入，可以直接进 JVM 单测。
 */
object ScreenshotStitcher {

    /** 最多取 64 个「相邻采样点比较」，正好塞进一个 Long。 */
    private const val MAX_HASH_BITS = 64

    /**
     * dHash 粗筛的汉明距离容差。
     *
     * 截图会经过 JPEG 有损压缩，同一条内容在两行上的 dHash 常差 1~2 bit；
     * 放到 3 bit 仍然能滤掉绝大部分无关行（一行 64 bit，差 3 bit 意味着
     * 横向笔画结构高度相似），再往大就会把「结构相近但内容不同」的行也放进来。
     */
    private const val HASH_TOLERANCE = 3

    /**
     * 精调阶段允许的平均灰度差（0..255）。
     *
     * 8/255 ≈ 3%，是「同一块内容两次截图」的正常噪声上限（缩放 + 压缩 + 抗锯齿）。
     * 再放宽，渐变背景里的相邻两行（每行差几级灰度）就会被误判成同一行，
     * 从而给出一个错误的、偏大的重叠量 —— 那是最危险的失败方式。
     */
    private const val MAX_MEAN_DIFF = 8.0

    /**
     * 逐行签名。
     *
     * 采样点数固定（默认 32）而非固定列步长：宽度不同时按归一化列位置取点，
     * 保证任意宽度都得到同维签名 —— 跨设备 / 跨缩放 / 不同 DPI 的两张截图才能直接比对。
     * 这是「通用性」的关键：旧实现用固定 colStep，宽图 32 点、窄图 16 点，
     * dHash 位数不同，汉明距离失去意义。
     *
     * [pixels] 为 ARGB int 数组（row-major）。前三参保持旧调用方式可用，
     * 原 `colStep` 位置参数已由采样点数取代（库内无调用方显式传 colStep）。
     */
    fun profile(pixels: IntArray, width: Int, height: Int, targetSamples: Int = 32): RowProfile {
        require(width > 0 && height > 0) { "宽高必须为正" }
        require(pixels.size.toLong() >= width.toLong() * height) { "像素数组长度不足" }

        // 至少 2 点才能做「相邻比较」得到 1 bit；把列位置映射到 [0, width-1]，
        // 用 c/(samples-1) 的归一化位置取点，使不同宽度的图落在相同的相对列上。
        val samples = targetSamples.coerceAtLeast(2)
        val denom = samples - 1
        val means = ShortArray(height)
        val hashes = LongArray(height)
        val gray = IntArray(samples)

        for (y in 0 until height) {
            val base = y * width
            var sum = 0
            for (c in 0 until samples) {
                val x = (c.toLong() * (width - 1) / denom).toInt()
                val p = pixels[base + x]
                val g = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                gray[c] = g
                sum += g
            }
            means[y] = (sum / samples).toShort()
            // 行内「右边比左边亮」的位模式：只保留横向笔画结构，对整体色偏不敏感
            var hash = 0L
            val bits = minOf(MAX_HASH_BITS, samples - 1)
            for (b in 0 until bits) {
                if (gray[b] > gray[b + 1]) hash = hash or (1L shl b)
            }
            hashes[y] = hash
        }
        return RowProfile(means, hashes)
    }

    /**
     * 估计 b 的头部有多少行与 a 的尾部重叠；返回 0 = 判定无重叠（宁可不拼，不可拼错）。
     *
     * 天然与宽度无关：两张图都先经 [profile] 归一化成同维行签名，这里只做行维度比对，
     * 所以宽度不同只要签名维度一致就能直接估重叠，无需提前把两图缩到同一尺寸。
     *
     * 两级：dHash 粗筛（快，但只能说明「结构像」）→ 逐行灰度均值精调（慢，但能定死位置）。
     * 只在精调的平均差足够小时才认账，任何一步对不上都返回 0。
     */
    fun estimateOverlap(
        a: RowProfile,
        b: RowProfile,
        minOverlap: Int = 24,
        maxOverlapFraction: Float = 0.5f
    ): Int {
        if (a.height == 0 || b.height == 0) return 0
        if (minOverlap <= 0) return 0

        // 重叠行数不可能超过后一张自身的一半：再大就等于「整张 b 都在 a 的尾部里」，
        // 这种时候多半是两张图内容高度雷同（比如同一页截了两次），拼了只会重复。
        val maxN = minOf((b.height * maxOverlapFraction).toInt(), a.height)
        if (maxN < minOverlap) return 0

        val head = b.hashes[0]
        var bestN = 0
        var bestDiff = Double.MAX_VALUE

        for (n in minOverlap..maxN) {
            val start = a.height - n
            if (start < 0) break

            // 粗筛：b 的首行必须能在这条候选位置上找到结构几乎相同的行
            if (java.lang.Long.bitCount(a.hashes[start] xor head) > HASH_TOLERANCE) continue

            // 纯色（空白 / 纯白状态栏）没有任何信息量：对上了也不能算重叠，
            // 否则「两张图顶部都是白边」会被拼成「重叠了 60 行」，直接删掉真实内容。
            if (isFlat(b.means, 0, n) || isFlat(a.means, start, a.height)) continue

            val diff = meanDiff(a.means, start, b.means, n)
            if (diff <= MAX_MEAN_DIFF && diff < bestDiff) {
                bestDiff = diff
                bestN = n
            }
        }
        return bestN
    }

    /** 区间内所有行均值是否几乎相同（±1 级灰度）。 */
    private fun isFlat(means: ShortArray, from: Int, to: Int): Boolean {
        if (to - from < 2) return true
        val base = means[from].toInt()
        for (i in from + 1 until to) {
            if (kotlin.math.abs(means[i].toInt() - base) > 1) return false
        }
        return true
    }

    /** 逐行灰度均值的平均绝对差。 */
    private fun meanDiff(a: ShortArray, aStart: Int, b: ShortArray, n: Int): Double {
        var sum = 0L
        for (k in 0 until n) {
            sum += kotlin.math.abs(a[aStart + k].toInt() - b[k].toInt())
        }
        return sum.toDouble() / n
    }
}