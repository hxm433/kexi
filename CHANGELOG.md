# 更新日志

本项目版本号与 `app/build.gradle.kts` 的 `versionName` / `versionCode` 一致。
历史评审与过程记录见 `docs/`（按当时版本留档，不代表当前事实）；`report/`、`.ai-review/` 等过程留档已清理。

## 0.1 (vc34) — 2026-12-04

- 对外版本号定版为 **0.1**（`versionCode 34` / `versionName "0.1"`）；本轮仅调整版本号，业务代码未改动。
- 重制功能演示视频：新口播稿（约 2257 字）逐段重新配时，成片 7:58 / 1080×1920 / 30fps，白字黑描边硬字幕；产物见 `交付-更换背景演示/04-成片/`。
- **开源发布**：仓库按 GitHub 规范整理并发布至 [`hxm433/kexi`](https://github.com/hxm433/kexi)——仅源码与文档入库，录屏/演示/构建产物/本机脚本不入库；v0.1 的 arm64 与 x86_64 安装包通过 GitHub Releases 分发。

## 1.32 (vc33) — 2026-11-29

- **导入通用性**：多图拼接改为固定采样点（任意宽度/DPI 可比对，去掉 ±1% 宽度限制）；JSON 规则包真正接入运行时（`dayAliases` / `sectionPatterns` / `weekSeparators` + 按表头关键词 `detect` 路由，未命中回落 GENERAL）；字段级置信度细化到 6 字段（`FieldScore(score+source+note)`），8 个解析器补齐打分。
- **架构拆分**：`ImportRepository 748→462`、`SettingsScreen 1477→239`、`MainViewModel 817→519`、`KexiRepository 713→191`（四大文件合计 −62%）；新增 `FormatRouter` / `OcrScheduleBuilder` / `DraftConfirmer` / `ScheduleStore` / `CourseWriter` / `OverlapGuard` / `BackupService` / `DataCleaner` / `SeedInitializer` / `GlassStyle` / `GlassPanel` / `GlassTokens`。
- **液态玻璃**：建立 `GlassTokens` 全局视觉规范；修复 `SwitchRow` 开启态不可辨识（disabled 配色）；内容折射在 mumu 上会 native crash，降级为壁纸路径并加 `drawing` 防自我引用。
- **体积 / 启动**：裁剪 PDFBox 日/韩 CMap（−0.47MB）；启动重叠清洗改为 `overlapDedupeVersion` 版本标记按需执行。
- **验收**：394 单测 / 0 失败；release 28.7MB；mumu 全链路 16 通过 / 0 失败 / 2 环境跳过。

## 1.31 (vc32) — 2026-11-27

- 上午 / 下午 / 晚上三段的起始时间改为可配置（设置页可改），不再是硬编码。
- 默认值保持 8:00 / 14:00 / 19:00；整段平移时段内间隔不变，其他两段不受影响。
- 新增 `SettingsStore.setGroupStartMinute()` 与 `Models.withGroupStart()`。
- 新增 `SettingsDefaultsTest`、`GroupedSchemeTest` 覆盖。

## 1.30 (vc31) — 2026-11-27

- 彻底移除午休：午休不是格子、不占课节编号，上午/下午/晚上之间没有任何中间格。
- 删除设置页「插入午休时段」入口；旧库启动时迁移历史 BREAK 槽位。
- UI 移除所有「午」标注；恢复默认按钮改名「恢复默认时间」。

## 1.29 (vc30) — 2026-11-26

- 上午/下午/晚上三段独立起排；顺延只在本段内，不跨段。
- 修复午休占格导致的节次跳号与课程错位。

## 1.28 (vc29) — 2026-11-24

- 新增常驻后台前台服务（`KeepAliveService`，specialUse），可开关、开机与冷启动自动恢复。
- 上课通知可点，通知携带 `courseId/dayOfWeek`，点击直达对应课程详情。
- 今日 / 本周小组件课程块可点击跳转；冷启动时等数据就绪后再消费深链事件。
- 修复 `START_STICKY` 在用户关闭常驻后复活服务的问题。

## 1.27 (vc28) — 2026-11-23

- P0 数据一致性修复、周视图调课、通知可见性修正；lint 清零。

## 1.26 (vc27) — 2026-11-21

- 导入遮罩与面板分层修复（Dialog 独立窗口导致遮罩压在面板背后）；卡片等高与文案折行修正。

## 1.25 (vc26) — 2026-11-21

- 修复 release 包 OCR 识别全程失效：aapt 默认压缩 `ppocr_dict.txt`，`openFd()` 打不开压缩条目。
- 资源统一 Stored（`noCompress += onnx/txt`），新增 `qc/check_ocr_assets.py` 打包后校验。
- 导入失败改为重开面板并常驻显示原因，不再只弹 toast。

## 1.24 (vc25) — 2026-11-21

- Excel (xlsx) 多工作表按 `workbook.xml` 顺序取，跳过 hidden 表。
- OCR 从 ML Kit 换为 PP-OCRv6 tiny + onnxruntime-android，全离线、体积从 47 MB 降至约 29 MB。
- 导入体积上限按文件头分档（ZIP 40 MB / PDF·图片 16 MB / 文本 2 MB）。

## 1.23 (vc24) — 2026-11-17

- 回退基线：移除 1.24~1.27 期间未提交的 Aether 新 UI 等全部改动。
