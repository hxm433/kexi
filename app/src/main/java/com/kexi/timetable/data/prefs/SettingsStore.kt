package com.kexi.timetable.data.prefs

import kotlinx.coroutines.flow.first
import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 偏好存储。
 *
 * **必须挂 `corruptionHandler`**：DataStore 文件一旦损坏（写入过程中掉电、
 * 磁盘故障、外部工具篡改），默认行为是把 `CorruptionException` 抛给读取方。
 * 而本项目在读它的是 `MainViewModel.settingsFlow` 的 `stateIn` 上游 —— 异常在
 * 那个协程里抛出，走 `viewModelScope` 的默认处理器 → **冷启动直接闪退**，
 * 且每次重开都一样，用户只能卸载重装才能恢复。
 *
 * 实测证据（模拟器 + debug 包，把 `settings.preferences_pb` 覆写成 8 个 0xFF 字节）：
 * ```
 * FATAL EXCEPTION: main
 * androidx.datastore.core.CorruptionException: Unable to parse preferences proto.
 *     at androidx.datastore.preferences.PreferencesMapCompat$Companion.readFrom(...)
 * Caused by: InvalidProtocolBufferException: ... input ended unexpectedly ...
 * ```
 *
 * 用「替换为空」策略：设置回到默认值（主题跟随系统、周次 20 周等），
 * 但**课表数据在 Room 里，不受影响**。丢设置远好于打不开应用。
 */
private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/** 全部偏好收敛成一个不可变快照，UI 只订阅它。 */
data class Settings(
    val currentSemesterId: Long = 0L,
    val currentTimetableId: Long = 0L,
    // 主题
    val themeMode: Int = 0,              // 0 跟随系统 / 1 浅 / 2 深；默认跟随系统
    val dynamicColor: Boolean = true,
    val wallpaperId: Int = 0,            // 0..2 内置渐变，3 = 相册图片
    val wallpaperUri: String? = null,
    val seedColor: Int = 0,
    // 液态玻璃
    val glassEnabled: Boolean = true,
    val blurLevel: Int = 1,              // 0 通透 1 默认 2 朦胧（只作用于内置渐变壁纸）
    /** 自定义背景的清晰度：0 清晰 / 1 轻微 / 2 柔和。默认「清晰」—— 用户选的照片就该看得清。 */
    val wallpaperSharpness: Int = 0,
    val refractionLevel: Int = 1,        // 0 关 1 默认 2 增强
    val aberration: Boolean = true,
    val depth: Boolean = true,
    val readabilityLevel: Int = 1,       // 0 关 / 1 默认 / 2 增强 → 0f / 0.3f / 1.0f
    val contrastLevel: Int = 1,          // 0 较低 / 1 默认 / 2 较高 → 0.82 / 1.1 / 1.45
    val saturationLevel: Int = 1,
    // 课表显示
    val cellHeight: Int = 64,
    // 上午 / 下午各多少节（剩下的算晚上）。分组只认这两个数，
    // 不按 12:00 / 18:00 硬切 —— 否则上午加一节会被算到下午去
    val morningCount: Int = 4,
    val afternoonCount: Int = 4,
    val cornerRadius: Int = 16,   // dp：课程块与面板共用；规范要求课程块 16dp
    /**
     * 诊断日志的详细程度：0 精简 / 1 标准 / 2 详细。
     *
     * 对应 [com.kexi.timetable.core.log.DiagLog.Verbosity]。
     * 默认标准：够定位多数问题，又不至于把缓冲塞满无关节点。
     */
    val diagVerbosity: Int = 1,
    val showTeacher: Boolean = true,
    val showRoom: Boolean = true,
    val showWeeks: Boolean = true,
    // 默认关闭：本周没有的课直接不显示。之前是「暗着的灰块」，
    // 用户会以为课还在、只是变灰了
    val showOtherWeekCourse: Boolean = false,
    // 提醒
    val reminderEnabled: Boolean = true,
    val reminderLead: Int = 10,
    val endReminderEnabled: Boolean = false,
    val quietStart: Int = 23 * 60,
    val quietEnd: Int = 7 * 60,
    /**
     * 常驻后台：开启后跑一个前台服务并挂常驻通知。
     *
     * 默认 **false**。理由：前台服务会在通知栏常驻一条不可划掉的通知，
     * 状态栏也会出现图标，这属于用户可见的「打扰」，必须由用户主动打开。
     * 不开也能收到提醒 —— 精确闹钟走 BroadcastReceiver，不依赖进程存活。
     * 真正需要它的是三类场景：部分国产 ROM 冻结后台进程导致闹钟丢失、
     * 需要更积极地重排被系统清理的闹钟、以及用户希望 App 常驻不被杀。
     */
    val keepAliveEnabled: Boolean = false,
    /**
     * 三段作息各自的起始时刻（当日分钟数）。
     *
     * 这三个是**默认值**，不是硬编码常量：用户可以在「时间与显示」里改。
     * 改完之后，该段的每一节按「起始 + 按节长/课间连排」重算，
     * 且只影响这一段，不牵动另外两段。
     *
     * 默认 08:00 / 14:00 / 19:00 —— 对应常见的「上午四节、下午四节、晚上三到四节」。
     */
    val morningStartMinute: Int = 8 * 60,
    val afternoonStartMinute: Int = 14 * 60,
    val eveningStartMinute: Int = 19 * 60,
    // 动效
    val animeEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    /**
     * 「同格重叠清洗」已执行到的版本号。
     *
     * 清洗本身幂等，但每次冷启动都全表扫一遍没有任何收益 —— 只有首次安装、
     * 或升级后需要清的历史脏数据。用版本号把「必须跑」与「已经跑过」区分开，
     * 详见 KexiApp 的启动块。
     */
    val overlapDedupeVersion: Int = 0
) {
    // 档位差要够大，否则用户"怎么选都一样"（实测 0.9/1.1/1.3 的对比度只差 4 个亮度单位）
    // 默认档从 0.5 降到 0.3：0.5 的白色遮罩会把玻璃卡片糊成「白纸」，用户反馈「很多部分不是液态玻璃」
    val readability: Float get() = when (readabilityLevel) { 0 -> 0f; 2 -> 1.0f; else -> 0.3f }
    val contrast: Float get() = when (contrastLevel) { 0 -> 0.82f; 2 -> 1.45f; else -> 1.1f }
    val saturation: Float get() = when (saturationLevel) { 0 -> 0.35f; 2 -> 1.85f; else -> 1.1f }
    val blurRadiusPx: Float get() = when (blurLevel) { 0 -> 2f; 2 -> 55f; else -> 25f }

    /**
     * 自定义背景的模糊半径。
     *
     * 内置渐变是「氛围」，糊一点没关系；用户自己选的照片糊了就白选了，
     * 所以这里单独一档，默认 0（原图直出），靠薄纱保证文字可读。
     */
    val customBlurRadiusPx: Int
        get() = when (wallpaperSharpness) { 1 -> 8; 2 -> 22; else -> 0 }
    val refractionHeightPx: Float get() = when (refractionLevel) { 0 -> 0f; 2 -> 110f; else -> 60f }
    val refractionAmount: Float get() = when (refractionLevel) { 0 -> 0f; 2 -> -1.25f; else -> -1.0f }

    companion object {
        /**
         * 上课提醒提前量的允许区间（分钟）。
         *
         * 放在这里而不是 [SettingsStore] 内部：UI 需要它来生成滚轮选项，
         * 而 `SettingsStore` 的 companion 是私有的（那是它的实现细节）。
         * 这两个值是**用户可见的规则**，属于 `Settings` 本身。
         */
        const val MIN_REMINDER_LEAD = 1
        const val MAX_REMINDER_LEAD = 60
    }
}

class SettingsStore(private val context: Context) {

    private companion object {
        /** 上午 / 下午各自最多的节数。 */
        const val MAX_SECTIONS_PER_HALF_DAY = 12
        /** 圆角（dp）：设置页滑块范围是 8–32，这里保持同一区间。 */
        const val MIN_CORNER_RADIUS = 8
        const val MAX_CORNER_RADIUS = 32
    }

    private object K {
        val currentSemesterId = stringPreferencesKey("current_semester_id")
        val currentTimetableId = stringPreferencesKey("current_timetable_id")
        val themeMode = intPreferencesKey("theme_mode")
        val dynamicColor = booleanPreferencesKey("dynamic_color_enabled")
        val wallpaperId = intPreferencesKey("wallpaper_id")
        val wallpaperUri = stringPreferencesKey("wallpaper_uri")
        val seedColor = intPreferencesKey("seed_color")

        val glassEnabled = booleanPreferencesKey("liquid_glass_enabled")
        val blurLevel = intPreferencesKey("glass_blur_level")
        val wallpaperSharpness = intPreferencesKey("wallpaper_sharpness")
        val refractionLevel = intPreferencesKey("liquid_glass_refraction_level")
        val aberration = booleanPreferencesKey("liquid_glass_chromatic_aberration_level")
        val depth = booleanPreferencesKey("liquid_glass_depth_effect_level")
        val readability = intPreferencesKey("liquid_glass_readability_level")
        val contrast = intPreferencesKey("liquid_glass_contrast_level")
        val saturation = intPreferencesKey("liquid_glass_saturation_level")

        val cellHeight = intPreferencesKey("display_cell_height")
        val morningCount = intPreferencesKey("scheme_morning_count")
        val afternoonCount = intPreferencesKey("scheme_afternoon_count")
        val cornerRadius = intPreferencesKey("display_corner_radius")
        val diagVerbosity = intPreferencesKey("diag_verbosity")
        val showTeacher = booleanPreferencesKey("display_show_teacher")
        val showRoom = booleanPreferencesKey("display_show_room")
        val showWeeks = booleanPreferencesKey("display_show_weeks")
        val showOtherWeek = booleanPreferencesKey("display_show_other_week")

        val reminderEnabled = booleanPreferencesKey("reminder_enabled")
        val keepAliveEnabled = booleanPreferencesKey("keep_alive_enabled")
        val morningStartMinute = intPreferencesKey("morning_start_minute")
        val afternoonStartMinute = intPreferencesKey("afternoon_start_minute")
        val eveningStartMinute = intPreferencesKey("evening_start_minute")
        val reminderLead = intPreferencesKey("reminder_lead_minutes")
        val endReminder = booleanPreferencesKey("end_reminder_enabled")
        val quietStart = intPreferencesKey("quiet_start_minute")
        val quietEnd = intPreferencesKey("quiet_end_minute")

        val anime = booleanPreferencesKey("anime_mode_enabled")
        val haptics = booleanPreferencesKey("haptics_enabled")
        val overlapDedupeVersion = intPreferencesKey("overlap_dedupe_version")
    }

    /**
     * **同步**读单个 `Int` 设置。
     *
     * 只给「应用启动早期就必须要知道」的场景用 —— 目前只有日志详细程度：
     * 若等到 UI 首帧再切档位，冷启动前几百毫秒内记的事件会按默认档写进缓冲，
     * 用户明明选了「精简」却仍看到 INFO 条目（实测确认过这个现象）。
     *
     * 只读一个 key、不构造整个 [Settings]，开销是大致一次文件读 + 一次解析。
     * 失败一律返回 [fallback]（DataStore 损坏也不该拖住冷启动）。
     */
    /**
     * 同步读结果的内存缓存。
     *
     * 为什么需要：这个方法会在 `Application.onCreate` 调用，属于冷启动关键路径。
     * DataStore 的首次读取要建文件索引、解析整个 preferences 文件 —— 即使只取一个 key
     * 也躲不掉。缓存后：
     * - 同一进程内只真正读一次；
     * - 之后的调用（如果有）是纯内存查表。
     *
     * 缓存**只存同步读过的 key**，不影响正常的 Flow 订阅。
     */
    private val blockingCache = java.util.concurrent.ConcurrentHashMap<String, Int>()

    fun readIntBlocking(key: Preferences.Key<Int>, fallback: Int): Int {
        blockingCache[key.name]?.let { return it }
        val v = runCatching {
            kotlinx.coroutines.runBlocking {
                context.settingsDataStore.data.first()[key] ?: fallback
            }
        }.getOrDefault(fallback)
        blockingCache[key.name] = v
        return v
    }

    /** 写入后让缓存失效，否则改完设置、下次同步读还会拿到旧值。 */
    private fun invalidateBlockingCache(key: Preferences.Key<Int>) {
        blockingCache.remove(key.name)
    }

    /** 日志详细程度的同步读法（0 精简 / 1 标准 / 2 详细）。 */
    fun diagVerbosityBlocking(): Int = readIntBlocking(K.diagVerbosity, 1)

    /** 「同格重叠清洗」已执行的版本号（同步读，启动期用）。0 = 从未清洗过。 */
    fun overlapDedupeVersionBlocking(): Int = readIntBlocking(K.overlapDedupeVersion, 0)

    val flow: Flow<Settings> = context.settingsDataStore.data.map { p ->
        Settings(
            currentSemesterId = p[K.currentSemesterId]?.toLongOrNull() ?: 0L,
            currentTimetableId = p[K.currentTimetableId]?.toLongOrNull() ?: 0L,
            themeMode = p[K.themeMode] ?: 0,
            dynamicColor = p[K.dynamicColor] ?: true,
            wallpaperId = p[K.wallpaperId] ?: 0,
            wallpaperUri = p[K.wallpaperUri],
            seedColor = p[K.seedColor] ?: 0,
            glassEnabled = p[K.glassEnabled] ?: true,
            blurLevel = p[K.blurLevel] ?: 1,
            wallpaperSharpness = p[K.wallpaperSharpness] ?: 0,
            refractionLevel = p[K.refractionLevel] ?: 1,
            aberration = p[K.aberration] ?: true,
            depth = p[K.depth] ?: true,
            readabilityLevel = p[K.readability] ?: 1,
            contrastLevel = p[K.contrast] ?: 1,
            saturationLevel = p[K.saturation] ?: 1,
            cellHeight = p[K.cellHeight] ?: 64,
            morningCount = p[K.morningCount] ?: 4,
            afternoonCount = p[K.afternoonCount] ?: 4,
            cornerRadius = p[K.cornerRadius] ?: 16,
            diagVerbosity = p[K.diagVerbosity] ?: 1,
            showTeacher = p[K.showTeacher] ?: true,
            showRoom = p[K.showRoom] ?: true,
            showWeeks = p[K.showWeeks] ?: true,
            showOtherWeekCourse = p[K.showOtherWeek] ?: false,
            reminderEnabled = p[K.reminderEnabled] ?: true,
            keepAliveEnabled = p[K.keepAliveEnabled] ?: false,
            morningStartMinute = p[K.morningStartMinute] ?: 8 * 60,
            afternoonStartMinute = p[K.afternoonStartMinute] ?: 14 * 60,
            eveningStartMinute = p[K.eveningStartMinute] ?: 19 * 60,
            reminderLead = p[K.reminderLead] ?: 10,
            endReminderEnabled = p[K.endReminder] ?: false,
            quietStart = p[K.quietStart] ?: 23 * 60,
            quietEnd = p[K.quietEnd] ?: 7 * 60,
            animeEnabled = p[K.anime] ?: true,
            hapticsEnabled = p[K.haptics] ?: true,
            overlapDedupeVersion = p[K.overlapDedupeVersion] ?: 0
        )
    }

    suspend fun setOverlapDedupeVersion(v: Int) {
        // 先失效同步缓存再写：否则同一进程内 blocking 读还会拿到旧版本号
        invalidateBlockingCache(K.overlapDedupeVersion)
        edit { it[K.overlapDedupeVersion] = v }
    }

    suspend fun setCurrentSemester(id: Long) = edit { it[K.currentSemesterId] = id.toString() }
    suspend fun setCurrentTimetable(id: Long) = edit { it[K.currentTimetableId] = id.toString() }
    suspend fun setThemeMode(v: Int) = edit { it[K.themeMode] = v }
    suspend fun setDynamicColor(v: Boolean) = edit { it[K.dynamicColor] = v }
    suspend fun setWallpaper(id: Int) = edit { it[K.wallpaperId] = id }

    suspend fun setWallpaperUri(uri: String?) = edit { p ->
        if (uri == null) p.remove(K.wallpaperUri) else p[K.wallpaperUri] = uri
    }
    suspend fun setSeedColor(v: Int) = edit { it[K.seedColor] = v }

    suspend fun setGlassEnabled(v: Boolean) = edit { it[K.glassEnabled] = v }
    suspend fun setBlurLevel(v: Int) = edit { it[K.blurLevel] = v }

    suspend fun setWallpaperSharpness(v: Int) = edit { it[K.wallpaperSharpness] = v }
    suspend fun setRefractionLevel(v: Int) = edit { it[K.refractionLevel] = v }
    suspend fun setAberration(v: Boolean) = edit { it[K.aberration] = v }
    suspend fun setDepth(v: Boolean) = edit { it[K.depth] = v }
    suspend fun setReadabilityLevel(v: Int) = edit { it[K.readability] = v }
    suspend fun setContrastLevel(v: Int) = edit { it[K.contrast] = v }
    suspend fun setSaturationLevel(v: Int) = edit { it[K.saturation] = v }

    suspend fun setCellHeight(v: Int) = edit { it[K.cellHeight] = v }

    // 下面三项的范围校验放在**存储层**，不放在 ViewModel：
    // 原来 cornerRadius 只在 MainViewModel 里 coerceIn(8,32)，而 morning/afternoon 在 Store 层。
    // 同一份数据两套防线，绕过 ViewModel 直接调 Store（导入、备份恢复、将来的新入口）
    // 就能写进非法值 —— cornerRadius 会变成负数或几千，drawRoundRect 直接失真甚至抛异常。
    // 校验跟着数据走，任何调用方都安全。
    suspend fun setDiagVerbosity(v: Int) {
        edit { it[K.diagVerbosity] = v.coerceIn(0, 2) }
        invalidateBlockingCache(K.diagVerbosity)
    }

    suspend fun setMorningCount(v: Int) = edit { it[K.morningCount] = v.coerceIn(0, MAX_SECTIONS_PER_HALF_DAY) }
    suspend fun setAfternoonCount(v: Int) = edit { it[K.afternoonCount] = v.coerceIn(0, MAX_SECTIONS_PER_HALF_DAY) }
    suspend fun setCornerRadius(v: Int) = edit { it[K.cornerRadius] = v.coerceIn(MIN_CORNER_RADIUS, MAX_CORNER_RADIUS) }
    suspend fun setShowTeacher(v: Boolean) = edit { it[K.showTeacher] = v }
    suspend fun setShowRoom(v: Boolean) = edit { it[K.showRoom] = v }
    suspend fun setShowWeeks(v: Boolean) = edit { it[K.showWeeks] = v }
    suspend fun setShowOtherWeek(v: Boolean) = edit { it[K.showOtherWeek] = v }

    suspend fun setReminderEnabled(v: Boolean) = edit { it[K.reminderEnabled] = v }

    /** 常驻后台开关。调用方负责在写入后真正启停前台服务。 */
    suspend fun setKeepAlive(v: Boolean) = edit { it[K.keepAliveEnabled] = v }

    /**
     * 改某一时段的起始时刻。`group` 0=上午 1=下午 2=晚上。
     *
     * 只写设置，不重建节次方案 —— 重建需要当前方案数据，属于 ViewModel 的职责
     * （`setGroupStart` 会先写这里再重建，保证两者一致）。
     *
     * 夹到 0..23:59：非法值进了 DataStore 会让整个方案算出越界时间。
     */
    suspend fun setGroupStartMinute(group: Int, minute: Int) = edit { p ->
        val v = minute.coerceIn(0, 24 * 60 - 1)
        when (group) {
            0 -> p[K.morningStartMinute] = v
            1 -> p[K.afternoonStartMinute] = v
            else -> p[K.eveningStartMinute] = v
        }
    }
    /**
     * 上课提醒提前量：**1–60 分钟**。
     *
     * 原来这里不设界，传 999 也能存进去 —— 排程时会算出「提前 16 小时」的提醒，
     * 而且标题写「还有 999 分钟上课」。界放在写入侧，读侧就不必防御。
     */
    suspend fun setReminderLead(v: Int) = edit {
        it[K.reminderLead] = v.coerceIn(Settings.MIN_REMINDER_LEAD, Settings.MAX_REMINDER_LEAD)
    }
    suspend fun setEndReminder(v: Boolean) = edit { it[K.endReminder] = v }
    suspend fun setQuiet(start: Int, end: Int) = edit { p ->
        p[K.quietStart] = start
        p[K.quietEnd] = end
    }

    suspend fun setAnime(v: Boolean) = edit { it[K.anime] = v }
    suspend fun setHaptics(v: Boolean) = edit { it[K.haptics] = v }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.settingsDataStore.edit { block(it) }
    }
}
