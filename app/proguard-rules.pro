

# ============ 课隙 · R8 保留规则 ============
# 原则：反射用到的类必须 keep，纯 Kotlin 数据类不用管。

# --- Room ---
-keep class com.kexi.timetable.data.db.entity.** { *; }
-keep class com.kexi.timetable.data.db.dao.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-dontwarn androidx.room.paging.**

# --- ONNX Runtime（JNI 回调 Java 层，类名不能混淆）---
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
# ORT 可选依赖（fragment / androidx 的部分类），本项目没用到
-dontwarn org.slf4j.**
-dontwarn com.google.protobuf.**

# --- PDFBox（用了反射读资源）---
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**

# --- Glance / AppWidget ---
-keep class com.kexi.timetable.widget.** { *; }
-keep class androidx.glance.** { *; }
-dontwarn androidx.glance.**

# --- DataStore / WorkManager ---
-keep class androidx.datastore.** { *; }
-keep class androidx.work.** { *; }

# --- 领域模型：备份 JSON 按字段名读写，不能混淆 ---
-keep class com.kexi.timetable.domain.model.** { *; }

# --- 广播接收器 / Provider / Activity（清单里按名字引用）---
-keep class com.kexi.timetable.reminder.** { *; }
-keep class com.kexi.timetable.provider.** { *; }
-keep class com.kexi.timetable.MainActivity { *; }

# 保留行号，崩溃栈才看得懂
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
