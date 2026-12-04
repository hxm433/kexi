# 课隙 · Kexi

> 本地优先的 Android 课程表 App。**无账号、无后端、无业务网络请求**——课表数据只存在这台设备上。
>
> 当前版本 **0.1**（versionCode 34）。安装包见 [GitHub Releases](https://github.com/hxm433/kexi/releases)。

## 特性

| 模块 | 能力 |
|---|---|
| 导入 | PDF 文字层与扫描件（PP-OCRv6 离线 OCR）、HTML 表格、DOCX、CSV/TSV、ics、分享文本、语义文本。解析后先进校对页，确认才写入 |
| 周视图 | 长按拖动换时间、拖底边改节数、点空白格直接加课、同格唯一（一格只允许一门课，冲突拦截） |
| 今日页 | 下一节课、倒计时、当日课程与日程 |
| 作息 | **上午 / 下午 / 晚上三段独立起排**，顺延不跨段；午休不是格子、不占课节编号；三段起始时间可在设置里改（默认 8:00 / 14:00 / 19:00） |
| 提醒 | 课前提醒、精确闹钟、开机重排、**常驻后台服务**（前台服务 specialUse，可开关） |
| 跳转 | 点击**通知**里的课程，直接跳到对应课程详情（冷启动也能正确落位） |
| 主题 | 深浅色一套 token、液态玻璃（真折射 + 色散 + 双向光源高光）、全局悬浮导航 |
| 数据 | Room + DataStore，导入批次可撤销，支持备份导出/恢复 |

## 下载安装

从 [Releases](https://github.com/hxm433/kexi/releases) 下载对应架构的安装包：

| 包 | 适用设备 |
|---|---|
| `kexi-0.1-arm64-release.apk` | 绝大多数 Android 手机（arm64-v8a） |
| `kexi-0.1-x86_64-release.apk` | x86_64 模拟器 / 平板（如 MuMu） |

```bash
adb install -r kexi-0.1-arm64-release.apk
```

> release 包目前仍使用 **debug 签名**，仅供体验；上架应用商店前必须换成正式 keystore。

## 构建

环境：**JDK 17 + Android SDK 34**。首次构建需要联网拉取依赖，之后可用 `--offline` 复用本地缓存。

```bash
# 真机包（arm64-v8a）
./gradlew.bat :app:assembleRelease -Pkexi.abi=arm64-v8a --console=plain

# 模拟器包（x86_64，默认 ABI）
./gradlew.bat :app:assembleRelease --console=plain

# 调试包（含 x86_64 / arm64 / armeabi-v7a）
./gradlew.bat :app:assembleDebug --console=plain

# JVM 单元测试
./gradlew.bat :app:testDebugUnitTest --console=plain
```

产物位于 `app/build/outputs/apk/release/`。

## 技术栈

| 类别 | 选型 |
|---|---|
| 语言 / 构建 | Kotlin 2.0.21、AGP 8.7.3、Gradle 8.9、KSP 2.0.21-1.0.28、JDK 17 |
| SDK | compileSdk / targetSdk 34，minSdk 26 |
| UI | Compose 1.7.5、Material3 1.3.1 |
| 数据 | Room 2.7.2（KSP）、DataStore Preferences 1.1.1 |
| 异步 / 后台 | Coroutines 1.8.1、WorkManager 2.9.1、AlarmManager 精确闹钟、前台 Service |
| 导入 | pdfbox-android 2.0.27.0、PP-OCRv6 tiny（onnx）+ onnxruntime-android 1.19.2，**全离线** |
| 测试 | JUnit 4.13.2 + org.json 20240303；JVM 单测 |
| 分发 | release 开启 R8 + 资源裁剪；**签名仍为 debug key** |

OCR 模型与字典放在 `app/src/main/assets/ocr/`，构建配置将它们标为 Stored（`noCompress += onnx/txt`），并由 `qc/check_ocr_assets.py` 在打包后校验。历史上曾因 aapt 默认压缩 `txt` 导致 release 包字典无法打开、识别全程失效，debug 包却正常。

## 目录结构

```
app/src/main/java/com/kexi/timetable/
  core/       日志与会话快照
  domain/     模型、周次/节次计算、三段作息、冲突检测
  data/       Room、DataStore、仓库、同步、备份
  importer/   解析链（PDF / OCR / DOCX / HTML / CSV / ics / 分享 / 语义文本）
  ui/         Compose 界面（今日、周视图、设置、编辑器、液态玻璃）
  reminder/   提醒调度、唤醒接收器、常驻后台服务
  provider/   只读课表 ContentProvider（signature 权限）
  di/         手写依赖容器
qc/           真机点击、包体与 OCR 资源校验脚本
docs/         现行规范（KX-V3）与视觉/核查文档
scripts/      辅助脚本（本机调试脚本不入库）
```

## 架构铁律

```
MainViewModel → KexiRepository → Room DAO → ScheduleSync
                                        └→ ReminderScheduler.rescheduleAll()
             → StateFlow<AppState> → Compose (collectAsState)
```

- UI 一律不碰 DAO；任何写操作后必须触发 `ScheduleSync`（300 ms 合并）。
- 设置走 `SettingsStore`（DataStore），不是 Room。
- 导入解析器保持纯函数，文件读取必须过 `CappedStream` 限流。
- 本地优先；**禁止重开** `usesCleartextTraffic`；网页/教务脚本导入已删除，不要重加。

## 文档

- 根目录 `README.md` 与 `app/build.gradle.kts` 是**当前事实的唯一权威来源**。
- 现行基线文档：[`docs/开发团队协作规范/KX-V3/00-现行基线.md`](docs/开发团队协作规范/KX-V3/00-现行基线.md)。
- 版本演进见 [`CHANGELOG.md`](CHANGELOG.md)。

## 已知限制（未做到）

1. **release 使用 debug 签名**，上架前必须换成正式 keystore。
2. release 包已在 MuMu 模拟器跑通全链路回归；提醒通知整条链路、FileProvider 分享导出等仍无自动化覆盖。
3. 上午 / 晚上起始时间的设置 UI 未逐项真机操作验证（下午起点已验证）。
4. 设置里的「恢复默认时间」会覆盖全部手工微调，且没有二次确认弹窗。
5. 液态玻璃的「内容折射」在 MuMu（SwiftShader）上会 **native crash**，因此默认只走壁纸路径；真机可开启。渐变壁纸下玻璃呈现为半透明属物理必然，需用「相册」照片壁纸验收。

## 许可

见 [`LICENSE`](LICENSE)（MIT）。若需其他协议，替换该文件即可。