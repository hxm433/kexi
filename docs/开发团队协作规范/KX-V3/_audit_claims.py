#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""KX-V3 文档断言审计：逐条核验「文档里写的」是否真在源码/配置/产物里。

基线：1.31 / versionCode 32 / HEAD 7640f05（2026-11-28 更新）。
设计变更（相对 1.23 版）：
  - 放弃脆弱的「行号锚定」，改用全文内容搜索。源码增删行不再产生假 FAIL。
  - 所有硬编码值同步到 1.31 真值。
  - 产物检查从 dist/ 改为 releases/（新仓库只保留最新版）。
只读，不改任何文件。输出：分类统计 + 逐条 PASS/FAIL。
"""
import os, re, subprocess, hashlib, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
MAIN = os.path.join(ROOT, "app/src/main/java")

results = []  # (类别, 断言, 证据位置, ok, 实得)


def add(cat, claim, where, ok, got=""):
    results.append((cat, claim, where, bool(ok), str(got).strip()[:120]))


def read(rel, encoding="utf-8"):
    p = os.path.join(ROOT, rel)
    try:
        with open(p, "r", encoding=encoding, errors="replace") as f:
            return f.read()
    except FileNotFoundError:
        return None


def grep_count(pattern, path, include=None):
    args = ["grep", "-r", "--include", include or "*.kt", "-c", "-E", pattern, path]
    try:
        out = subprocess.run(args, capture_output=True, text=True, encoding="utf-8").stdout
    except Exception as e:
        return 0, str(e)
    total = 0
    for ln in out.splitlines():
        if ":" in ln:
            try:
                total += int(ln.rsplit(":", 1)[1])
            except ValueError:
                pass
    return total, ""


# ---------- 1. 源码规模 ----------
kt = []
for dp, _, fs in os.walk(MAIN):
    for f in fs:
        if f.endswith(".kt"):
            kt.append(os.path.join(dp, f))
n_files = len(kt)
n_lines = 0
for f in kt:
    with open(f, encoding="utf-8", errors="replace") as fh:
        n_lines += sum(1 for _ in fh)

add("源码规模", "主源码 91 个 .kt", "find app/src/main/java -name *.kt", n_files == 91, n_files)
add("源码规模", "主源码 21163 行", "wc -l 全部 .kt", n_lines == 21163, n_lines)

tfiles = []
for dp, _, fs in os.walk(os.path.join(ROOT, "app/src/test")):
    for f in fs:
        if f.endswith(".kt"):
            tfiles.append(os.path.join(dp, f))
add("源码规模", "单测 59 个文件", "find app/src/test -name *.kt", len(tfiles) == 59, len(tfiles))
n_testcls = sum(1 for f in tfiles if f.endswith("Test.kt"))
add("源码规模", "其中 50 个 *Test.kt", "文件名后缀", n_testcls == 50, n_testcls)

n_test, _ = grep_count(r"@Test", os.path.join(ROOT, "app/src/test"))
add("源码规模", "@Test 388 个", "grep @Test app/src/test", n_test == 388, n_test)

fix = os.path.join(ROOT, "app/src/debug/assets/fixtures")
add("源码规模", "夹具 24 份", "ls app/src/debug/assets/fixtures", len(os.listdir(fix)) == 24, len(os.listdir(fix)))
parser_dir = os.path.join(MAIN, "com/kexi/timetable/importer/parser")
add("源码规模", "解析器 15 个", "ls importer/parser/*.kt",
    len([f for f in os.listdir(parser_dir) if f.endswith(".kt")]) == 15,
    len([f for f in os.listdir(parser_dir) if f.endswith(".kt")]))

# ---------- 2. 构建配置（全文内容搜索，不再依赖行号） ----------
gradle = read("app/build.gradle.kts") or ""
for needle, label in [
    ("compileSdk = 34", "compileSdk 34"),
    ('applicationId = "com.kexi.timetable"', "applicationId"),
    ("minSdk = 26", "minSdk 26"),
    ("targetSdk = 34", "targetSdk 34"),
    ("versionCode = 32", "versionCode 32"),
    ('versionName = "1.31"', "versionName 1.31"),
    ("isMinifyEnabled = true", "R8 开启"),
    ("isShrinkResources = true", "资源裁剪"),
    ('signingConfig = signingConfigs.getByName("debug")', "release 仍用 debug 签名"),
    ("VERSION_17", "JDK 17"),
    ('noCompress += listOf("onnx", "txt")', "OCR 资源全 Stored"),
]:
    add("构建配置", label, "app/build.gradle.kts", needle in gradle, "")

root_gradle = read("build.gradle.kts") or ""
for pat, label in [
    ('version "8.7.3"', "AGP 8.7.3"), ('"2.0.21"', "Kotlin 2.0.21"), ('"2.0.21-1.0.28"', "KSP 2.0.21-1.0.28"),
]:
    add("构建配置", label, "build.gradle.kts", pat in root_gradle, "")
add("构建配置", "Gradle 8.9", "gradle/wrapper/gradle-wrapper.properties",
    "gradle-8.9-bin" in (read("gradle/wrapper/gradle-wrapper.properties") or ""), "")

for dep, label in [
    ("compose.ui:ui:1.7.5", "Compose 1.7.5"), ("material3:1.3.1", "Material3 1.3.1"),
    ("room-runtime:2.7.2", "Room 2.7.2"), ("datastore-preferences:1.1.1", "DataStore 1.1.1"),
    ("work-runtime-ktx:2.9.1", "Work 2.9.1"), ("glance:1.1.1", "Glance 1.1.1"),
    ("kotlinx-coroutines-android:1.8.1", "Coroutines 1.8.1"),
    ("pdfbox-android:2.0.27.0", "PdfBox 2.0.27.0"),
    ("onnxruntime-android:1.19.2", "ONNX Runtime 1.19.2"),
    ("junit:junit:4.13.2", "JUnit 4.13.2"),
]:
    add("构建配置", label, "app/build.gradle.kts", dep in gradle, "")

ocr_dir = os.path.join(ROOT, "app/src/main/assets/ocr")
ocr_files = sorted(os.listdir(ocr_dir)) if os.path.isdir(ocr_dir) else []
add("构建配置", "OCR 资源 3 件（det/rec onnx + 字典）", "app/src/main/assets/ocr",
    len(ocr_files) == 3 and any(f.endswith(".onnx") for f in ocr_files)
    and any("dict" in f for f in ocr_files), ",".join(ocr_files))

# ---------- 3. 源码锚定（全文搜索） ----------
manifest = read("app/src/main/AndroidManifest.xml") or ""
for needle, label in [
    ('android:protectionLevel="signature"', "课表权限 signature"),
    ('android:readPermission="com.kexi.timetable.permission.READ_SCHEDULE"', "Provider 只读权限"),
    ('android:foregroundServiceType="specialUse"', "常驻前台服务 specialUse"),
    ("FOREGROUND_SERVICE_SPECIAL_USE", "前台服务权限声明"),
]:
    add("源码锚定", label, "AndroidManifest.xml", needle in manifest, "")

liquid = read("app/src/main/java/com/kexi/timetable/ui/glass/LiquidGlass.kt") or ""
for needle, label in [
    ("val bodyAlpha = if (light) 0.08f else 0.42f", "玻璃主体透明度"),
    ("val contrast: Float = 1.1f", "对比度默认值"),
]:
    add("源码锚定", label, "LiquidGlass.kt", needle in liquid, "")

block = read("app/src/main/java/com/kexi/timetable/ui/schedule/CourseBlock.kt") or ""
add("源码锚定", "tall 判据 span >= 2", "CourseBlock.kt", "val tall = block.span >= 2" in block, "")
add("源码锚定", "单节块手柄已覆盖（不再是 !ghost && tall）", "CourseBlock.kt",
    "handleH = if (tall) 14.dp else" in block, "")
add("源码锚定", "网页导入已移除（说明性注释）", "ImportSheet.kt",
    "网页导入（内置 WebView 去学校教务系统抓取）已移除" in
    (read("app/src/main/java/com/kexi/timetable/importer/ui/ImportSheet.kt") or ""), "")

mv = read("app/src/main/java/com/kexi/timetable/ui/vm/MainViewModel.kt") or ""
add("源码锚定", "写后同步封装 syncSideEffects", "MainViewModel.kt", "private fun syncSideEffects()" in mv, "")
add("源码锚定", "ScheduleSync 在 MainViewModel 调用，不在 Repository", "MainViewModel.kt / KexiRepository.kt",
    "ScheduleSync" in mv and "ScheduleSync" not in
    (read("app/src/main/java/com/kexi/timetable/data/repo/KexiRepository.kt") or ""), "")

add("源码锚定", "300ms 合并写后同步", "ScheduleSync.kt",
    "delay(300)" in (read("app/src/main/java/com/kexi/timetable/data/ScheduleSync.kt") or ""), "")
add("源码锚定", "手写依赖容器", "AppContainer.kt",
    "手写依赖容器" in (read("app/src/main/java/com/kexi/timetable/di/AppContainer.kt") or ""), "")

# 三段作息（1.29~1.31 新增能力）
models = read("app/src/main/java/com/kexi/timetable/domain/model/Models.kt") or ""
for needle, label in [
    ("fun grouped(", "grouped 可配置起点"),
    ("morningStart: Int = 8 * 60", "上午默认 8:00"),
    ("afternoonStart: Int = 14 * 60", "下午默认 14:00"),
    ("eveningStart: Int = 19 * 60", "晚上默认 19:00"),
    ("fun withGroupStart(", "整段平移方法"),
]:
    add("三段作息", label, "Models.kt", needle in models, "")

settings = read("app/src/main/java/com/kexi/timetable/data/prefs/SettingsStore.kt") or ""
add("三段作息", "三段起点持久化 + setGroupStartMinute", "SettingsStore.kt",
    "morningStartMinute" in settings and "setGroupStartMinute" in settings, "")

nav = read("app/src/main/java/com/kexi/timetable/ui/NavInbox.kt") or ""
add("跳转链路", "通知/组件深链 NavInbox", "NavInbox.kt", "NavInbox" in nav, "")
keep = read("app/src/main/java/com/kexi/timetable/reminder/KeepAliveService.kt") or ""
add("跳转链路", "常驻前台服务 KeepAliveService", "KeepAliveService.kt",
    "FOREGROUND_SERVICE_TYPE_SPECIAL_USE" in keep, "")

# ---------- 4. 结构性断言 ----------
db = read("app/src/main/java/com/kexi/timetable/data/db/AppDatabase.kt") or ""
add("源码锚定", "Room 9 张实体表", "AppDatabase.kt entities=[...]",
    len(re.findall(r"^\s+\w+Entity::class", db, re.M)) == 9,
    len(re.findall(r"^\s+\w+Entity::class", db, re.M)))
add("源码锚定", "Room 7 个 DAO / version 3 / 迁移 + fallback", "AppDatabase.kt",
    db.count("abstract fun") == 7 and "version = 3" in db
    and "MIGRATION_1_2" in db and "MIGRATION_2_3" in db and "fallbackToDestructiveMigration" in db,
    f"dao={db.count('abstract fun')}")

repo = read("app/src/main/java/com/kexi/timetable/data/repo/KexiRepository.kt") or ""
add("源码锚定", "写方法在 Room 事务内（withTransaction）", "KexiRepository.kt",
    "withTransaction" in repo and repo.count("withTransaction") >= 3, repo.count("withTransaction"))
add("源码锚定", "状态为单一 StateFlow + WhileSubscribed(5s)", "MainViewModel.kt",
    "stateIn" in mv and "WhileSubscribed(5_000)" in mv, "")
add("源码锚定", "syncSideEffects 调用点 ≥ 10 处", "MainViewModel.kt",
    mv.count("syncSideEffects()") >= 10, mv.count("syncSideEffects()"))

# ---------- 5. 禁止重加清单 ----------
for term in ["JiaowuWebActivity", "JiaowuScriptParser", "SOURCE_JIAOWU", "usesCleartextTraffic",
             "aether", "CrashGuard"]:
    hits = subprocess.run(["grep", "-rl", term, os.path.join(ROOT, "app/src")],
                          capture_output=True, text=True).stdout.strip()
    add("禁止重加", f"app/src 无 {term}", "grep -rl app/src/", not hits, len(hits.splitlines()))

# ---------- 6. 环境/产物 ----------
rel = os.path.join(ROOT, "releases")
apks = sorted(f for f in os.listdir(rel) if f.endswith(".apk")) if os.path.isdir(rel) else []
add("产物", "releases/ 只有最新版 1 个 APK", "ls releases/", len(apks) == 1, ",".join(apks))
if apks:
    p = os.path.join(rel, apks[0])
    h = hashlib.sha256(open(p, "rb").read()).hexdigest()
    add("产物", "1.31 包 sha256 = 4789ca91…119945", "sha256sum releases/",
        h.startswith("4789ca91") and h.endswith("119945"), h)

suite = read("qc/final_suite.py") or ""
add("脚本路径", "final_suite 硬编码 --offline", "qc/final_suite.py", "--offline" in suite, "")
add("已知缺口", "final_suite 单测下限仍为 97（未随 388 上调）", "qc/final_suite.py",
    "total >= 97" in suite, "")
for s in ["shot.sh", "adb.sh", "test_import.sh", "qc/final_suite.py", "qc/check_ocr_assets.py"]:
    add("脚本路径", f"{s} 存在", s, os.path.isfile(os.path.join(ROOT, s)), "")
for s in ["qc/shot.sh", "qc/live.sh", "qc/shots", "交接文档.md"]:
    add("脚本路径", f"{s} 不存在（已删/已移）", s, not os.path.exists(os.path.join(ROOT, s)), "")

# ---------- 7. git ----------
def git(*a):
    return subprocess.run(["git", "-C", ROOT] + list(a), capture_output=True, text=True).stdout.strip()


add("git", "HEAD 以 7640f05 起始（1.31 基线）", "git rev-parse",
    git("rev-parse", "HEAD").startswith("7640f05"), git("rev-parse", "--short", "HEAD"))
add("git", "提交数 31（后续整理提交会增加）", "git rev-list --count",
    int(git("rev-list", "--count", "HEAD") or 0) >= 31,
    git("rev-list", "--count", "HEAD"))

# ---------- 8. 文档自述 ----------
kxv3_readme = read("docs/开发团队协作规范/KX-V3/README.md") or ""
add("文档自述", "KX-V3/README 不硬编码易过期的文档总行数", "KX-V3/README.md",
    ("9908" not in kxv3_readme and "9103 行" not in kxv3_readme), "")

# ---------- 输出 ----------
cats = {}
for c, _, _, ok, _ in results:
    cats.setdefault(c, [0, 0])
    cats[c][1] += 1
    if ok:
        cats[c][0] += 1

print("=" * 78)
print("KX-V3 断言审计结果（基线 1.31 / vc32）")
print("=" * 78)
for c, (ok, tot) in cats.items():
    print(f"  {c:<10} {ok}/{tot}" + ("  ✓" if ok == tot else f"  ✗ {tot-ok} 项不符"))
print("-" * 78)
total = len(results)
passed = sum(1 for r in results if r[3])
print(f"  合计 {passed}/{total} 通过，{total-passed} 项不符")
print("=" * 78)
for c, claim, where, ok, got in results:
    if not ok:
        print(f"FAIL [{c}] {claim}\n       证据={where}\n       实得={got}\n")
sys.exit(0 if passed == total else 1)
