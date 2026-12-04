package com.kexi.timetable.di

import android.content.Context
import com.kexi.timetable.data.db.AppDatabase
import com.kexi.timetable.data.prefs.SettingsStore
import com.kexi.timetable.data.repo.KexiRepository

/**
 * 手写依赖容器：这个规模（9 张表 / 7 个 DAO / 1 个仓储）用 Hilt 只会增加编译风险。
 */
class AppContainer(context: Context) {
    val db: AppDatabase = AppDatabase.build(context)
    val settingsStore: SettingsStore = SettingsStore(context)
    val repo: KexiRepository = KexiRepository(db, settingsStore)
}
