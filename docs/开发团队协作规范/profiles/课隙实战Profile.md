> 实例层／项目专属层文件；具体技术值允许出现；不改写基座制度条款。
> 分册来源：团队成员「寇豆码（Kou）· 工程师」产出，产出经主理人齐活林中转。所属增量：`KX-ADAPT-1.0`（v2.1 基座之上的课隙项目适配增量，第 ③ 棒 T01）。
> 本件沿用 `chapters/05` §5.3 Profile 契约模板字段名**逐字一致**；`PROFILE_ID` 守中性类别代号，真实项目身份与绝对路径只写入本件末尾的**实例层扩展字段**（附加键，不视为对 §5.3 契约模板的修订）。P01–P11 填值以 `过程记录/14-增量设计-课隙适配与任务分解.md` §6 最终填值表与 §2 源码实锤表为唯一真值。

---

# 课隙实战 Profile（P01–P11 真实填值 ＋ 实例层扩展字段）

## 1. 适用与边界

| 项 | 值 |
|---|---|
| 载体类别 | **实战 Profile**（P01–P11 真实填值），区别于 `profiles/示例Profile与演练记录.md` 的「示例/演练 Profile（中性虚构）」 |
| 分类依据 | `profiles/Profile分类与适用对象声明.md`（R-ISO-1~3） |
| 基线 | 《开发团队协作规范与交付流程 v2.1 · 缺陷修复（通用化基座增量版本）》；`BASELINE_REF` 只引用 `v2.1`，不做版本跃迁 |
| 事实真值 | `源码 > 交接文档`；凡冲突采信源码并在 `project-kexi/README-课隙适配总览.md` 附录 B 登记偏差，**不回写** `D:/app/kexi/交接文档.md` |
| 落层 | 本件属实例层；具体值只落实例层，基座制度正文（`chapters/01–05`、README §1–§5、模板库制度条款）**0 行改动** |
| 判定边界 | **实战 Profile 为填值载体，不纳入 B1–B6 命中判定**（DA-KX-03，澄清见分类声明与总览，不改写 §4.11 原文） |
| DoD 边界 | §1.7 DoD 第 4/5 项「绑定值均为 `{{参数名}}` 槽位」「举例段落标注」约束对象是**基座正文**；本件为实例层载体，具体值允许出现（DA-KX-04，不改写 §1.7 原文） |
| 唯一变更白名单 | `CHG-KX-01~07`（7 条，不新增编号）；本件归入 `CHG-KX-05` 的 `profiles/` 新增范围 |

> 编号纪律：本件只使用 `KX-` 项目前缀（`P01~P11` / `CHG-KX-*` / `DA-KX-*` / `D-KX-*` / `NV-KX-*` / `S-xx` / `DA-F-*`）；基座 `INV / P / V / RO / B / AC-V2 / REQ-V2 / LI / DA-V2` **只引用、不重排、不混编**。

---

## 2. Profile 契约（字段名与 §5.3 契约模板逐字一致）

```yaml
PROFILE_ID: "ANDROID-COMPOSE-01@v2.1"          # 中性类别代号；不含真实项目名/绝对路径
PROFILE_VERSION: "2.1"
BASELINE_REF: "v2.1"                            # 只引用基座版本，不跃迁
OWNER: "寇豆码（Kou）· 工程师；经主理人齐活林中转登记"
P01_STACK_FAMILY: "CMP-ANDROID-01（编译型 · Android 原生 Kotlin/JVM ＋ AGSL 着色器；类别代号守中性）"
P02_RUNTIME_FRAMEWORK: "Kotlin 2.0.21 / Jetpack Compose（BOM；实读 ui/foundation/animation 1.7.5、material3 1.3.1） / Room 2.7.2（KSP 2.0.21-1.0.28） / DataStore-Preferences 1.1.1 / WorkManager 2.9.1 / Glance 1.1.1 / ML Kit text-recognition-chinese 16.0.1（-Pocr=online 切换 play-services 版） / pdfbox-android 2.0.27.0 / coroutines-android 1.8.1"
P03_ARCH_PATTERN: "单向分层：MainViewModel → KexiRepository → Room DAO → ScheduleSync → StateFlow → Compose；手写 DI（di/AppContainer.kt，无 Hilt）；UI 不直接碰 DAO"
P04_LAYOUT_ROOT: "app/src/main/java/com/kexi/timetable/；相对映射 data/ domain/ di/ importer/ provider/ reminder/ ui/ widget/ ＋ 顶层 KexiApp.kt/MainActivity.kt；80 个 .kt / 15683 行（S-09）"
P05_NAMING_STYLE: "Kotlin 官方代码约定 ＋ 源码既有约定（以源码为唯一风格真值）；项目内无 .editorconfig / ktlint / detekt / 独立风格文档（find 0 命中）→「风格文档引用标识」NOT VERIFIED（NV-KX-03 / D-KX-10），不虚构标识"
P06_DIAGRAM_DIALECT: "Mermaid（flowchart / sequenceDiagram / classDiagram / graph）"
P07_DEP_DECL_FORMAT: "Gradle Kotlin DSL app/build.gradle.kts；依赖坐标以字面量字符串硬编码于 dependencies{}（implementation / ksp / testImplementation / debugImplementation），版本内联；含 findProperty(\"ocr\") 条件分支；插件版本在根 build.gradle.kts 的 plugins{} 以 version \"x\" apply false 声明；项目内无 version catalog、无 libs.versions.toml（S-05 / D-KX-02）"
P08_BUILD_TOOLCHAIN: "AGP 8.7.3 / Kotlin 2.0.21 / KSP 2.0.21-1.0.28 / Gradle 8.9（腾讯镜像 mirrors.cloud.tencent.com） / compileSdk 34 / minSdk 26 / targetSdk 34 / Java 17 / R8（release isMinifyEnabled = true） / 3 条构建命令必带 --offline（S-03 / S-04）"
P09_TEST_TOOLCHAIN: "./gradlew.bat :app:testDebugUnitTest --offline --console=plain（132 条 JVM 单测，当前是否全绿 NOT VERIFIED，NV-KX-02） / qc/final_suite.py（存在；「19 项」计数 NOT VERIFIED：可数 case_ 12、record( 30，源码无 19 断言，NV-KX-01） / 截图脚本实为 qc/shot.sh（qc/live.sh 不存在，D-KX-04） / app/src/debug/java/.../DebugImportReceiver.kt / app/src/debug/assets/fixtures/（24 份样本，仅 debug 源集，S-13）"
P10_UI_DRAFT_MEDIUM: "源码参数冻结表（ui/glass/LiquidGlass.kt 精确取值）＋ qc/ 根目录真机截图 png（10 张，由 qc/shot.sh 生成，默认输出 qc/shot.png）"
P11_DELIVERABLE_SUBDIR: "dist/（APK） / report/（报告） / qc/（验收套件与截图） / docs/开发团队协作规范/project-kexi/（规范增量） / docs/开发团队协作规范/过程记录/（13、14）"
FIELD_BINDING:
  T-FIELD: "九要素字段取值映射沿用 过程记录/14 §5.3；本次为规范文档增量，不引入运行时框架"
  T-GRAPH: "Mermaid flowchart（过程记录/14 §5.4 T-GRAPH）；依赖汇总与中转一律经主理人节点"
  DA-FIELD: "共享知识四项字段挂接沿用 过程记录/14 §5.5；待明确事项见 §11.1 DA-F-T01~T08"
FALLBACK_REF: "RO-1~4 挂接，逐字沿用 v1.0 OQ+RO-1~4 判定口径（chapters/05 §5.3）；本次仅登记挂接：RO-4 未触发（P10 承载形式存在，缺省条件不成立，见 DA-KX-02 → 总览 §分歧登记），RO-1/RO-2/RO-3 均未启用；不改 §5.3 原文"
DA-V2: "沿用 DA-V2-001~004 登记结构；本次不新增 DA-V2 编号，项目层条目使用 DA-KX-* 前缀（登记于 project-kexi/README-课隙适配总览.md 与 过程记录/14 §11.1）"
DECLARATION: "本 Profile 仅填值，不改写基座正文；取值不跨 Profile 引用"
```

> `DECLARATION` 沿用 `chapters/05` §5.3 原句逐字一致；`FIELD_BINDING` / `FALLBACK_REF` / `DA-V2` / `DECLARATION` 四项齐备，否则依 §5.3 矩阵「G0 不通过」。

---

## 3. 实例层扩展字段（OQ-KX-02 补强 · 附加键，不进 §5.3 契约模板）

| 扩展字段 | 填值 | 用途 | 约束 |
|---|---|---|---|
| `PROJECT_REAL_NAME` | `com.kexi.timetable` | 承载真实项目身份 | 不写入 `PROFILE_ID` |
| `PROJECT_ROOT` | `D:/app/kexi` | 承载真实项目路径 | 绝对路径只出现在实例层文件；B1–B6 扫描对象不含本件 |
| `PROJECT_VERSION_ANCHOR` | `app/build.gradle.kts:16-17`（27 / 1.26） | 版本唯一真值判据（OQ-KX-04 / S-01 / S-15） | `dist/` 1.27/vc28 登记「回退前产物，不得作为版本依据」 |
| `PROJECT_BASELINE_TRUTH` | `源码 > 交接文档` | 「交接文档非唯一事实源」落地 | 5 条偏差只在项目层登记（`KX-05`），不回写交接文档 |
| `P10_DIVERGENCE_REF` | `DA-KX-02 → 总览 §分歧登记` | P10 与 §5.2 缺省口径的分歧索引 | 不改基座、不新增 `DA-V2`、不触发 RO-4 |

> 扩展字段**不视为对 §5.3 契约模板的修订**，仅为实例层文件的附加键；`PROFILE_ID` 仍为中性类别代号 `ANDROID-COMPOSE-01@v2.1`，`PROFILE_VERSION`＝`2.1`，`BASELINE_REF`＝`v2.1`。

---

## 4. P10 填真实值、不走 RO-4 的登记（DA-KX-02 结论）

| 项 | 内容 |
|---|---|
| 结论 | **填真实值，不触发 RO-4**；RO-4 未启用、不新增 `DA-V2` 编号 |
| 理由 | §5.2 参数字典与 §5.3 契约模板对 P10 的缺省处置「置不适用 ＋ 登记 DA-V2 ＋ 回退 RO-4」针对「UI 设计稿承载形式缺失」；课隙存在确定承载物（源码参数冻结表 ＋ `qc/` 根目录 10 张 png ＋ 生成脚本 `qc/shot.sh`），缺省条件不成立 |
| 登记位置 | ① 本件 `P10_UI_DRAFT_MEDIUM`；② `project-kexi/README-课隙适配总览.md` 分歧登记 1 条；③ `profiles/Profile分类与适用对象声明.md`（P10 真实值只落实例层）；④ `KX-08` 登记 `qc/live.sh`／`qc/shots/` 证伪（D-KX-03/04） |
| 原文约束 | **不改 `chapters/05` §5.2 / §5.3 原文**；这是对缺省口径的适用条件澄清，不是契约修订 |
| 分歧登记 | 若 QA 判定「可选参数一律须走缺省」，按 `DA-F-T05` 经主理人转 PM 重开 AC；本件不预下结论 |

---

## 5. P01–P11 填值取证索引（以 `过程记录/14` §2 源码实锤表为唯一真值）

| 参数 | 取证编号 | 关键取证命令（可复现） |
|---|---|---|
| P01 / P02 / P08 | S-01、S-03、S-04 | `Read app/build.gradle.kts`（16-17、10/14/15、28、65-109）；`Read build.gradle.kts`（根 2-5）；`Read gradle/wrapper/gradle-wrapper.properties`（3） |
| P03 | S-18 | `grep -rln "createImportBatch" app/src/main/java`；核对 `di/AppContainer.kt` 实存 |
| P04 | S-09、S-11 | `find app/src/main/java -name "*.kt" \| wc -l`（→80）；`find app/src/main/java -name "*.kt" -exec cat {} + \| wc -l`（→15683）；`find .../ui -name "*.kt" \| wc -l`（→27） |
| P05 | D-KX-10、NV-KX-03 | `find . -maxdepth 3 \( -iname "*ktlint*" -o -iname "*detekt*" -o -iname ".editorconfig" -o -iname "*codestyle*" \) -print`（→0 命中） |
| P07 | S-05、D-KX-02 | `find . -name "libs.versions.toml"`（→0 命中）；`find gradle -type f` |
| P09 | S-17、D-KX-04、D-KX-06、NV-KX-01/02 | `test -f qc/live.sh`（→NOT FOUND）；`cat qc/shot.sh`；`grep -c "^def case_" qc/final_suite.py`（→12）；`grep -c "record(" qc/final_suite.py`（→30）；`find qc -maxdepth 1 -name "*.png" \| wc -l`（→10） |
| P10 | S-17、D-KX-03、DA-KX-02 | `test -d qc/shots`（→NOT FOUND）；`find qc -maxdepth 1 -name "*.png" -printf "%f\n" \| sort` |
| P11 | S-15、S-19、§11.2 已知偏离 1 | `aapt dump badging`（1.26→vc27/1.26；1.27→vc28/1.27）；`git branch -a`（`main` ＋ `backup-before-revert-1.26`） |

> **证伪项（已核实「不存在」，非 NOT VERIFIED）**：`gradle/libs.versions.toml`、`qc/live.sh`、`qc/shots/`。三者均为否定结论，不得写作存在路径。

---

## 6. 三层落点与依赖（单向）

> 【项目实例层示意，非固定值】本图只示意本件的落层与单向依赖；基座层无任何引用 Profile 取值的出边。

```mermaid
flowchart TB
  PF["profiles/课隙实战Profile.md<br/>本件：P01–P11 真实填值 + 5 扩展字段"]
  PD["profiles/Profile分类与适用对象声明.md<br/>分类 / R-ISO-1~3 / 适用对象澄清"]
  OV["project-kexi/README-课隙适配总览.md<br/>指针 / 6 行 diff 登记 / 分歧登记"]
  PCFG["chapters/05 §5.3 Profile 契约模板（0 改动）"]
  PLST["chapters/05 §5.2 参数字典 P01~P11（0 改动）"]
  RULE["基座层：制度契约 RULE · INV-01~20<br/>chapters/01–05 · README §1–§5 · 模板库制度条款"]
  PF -.填值·字段名逐字一致.-> PCFG
  PD -.适用对象澄清·不改写原文.-> PCFG
  OV -.引用.-> PF
  OV -.引用.-> PD
  PLST -.登记于.-> PCFG
  PCFG -.遵循槽位.-> RULE
```

---

## 7. 本规范没做到什么（依用户 §9 沟通纪律，事实陈述，不粉饰）

1. **未逐行复核 P01–P11 全部源码取值**：本件填值以 `过程记录/14` §2 源码实锤表为唯一真值直接引用，工程师本棒未重新实读 `app/build.gradle.kts` 全文、`dependencies{}` 全部坐标、`LiquidGlass.kt` 全文；实质取证由第 ② 棒架构师完成。
2. **未核实 P05「风格文档引用标识」、P09「19 项」、132 条单测当前是否全绿**：分别标 `NOT VERIFIED`（NV-KX-03、NV-KX-01、NV-KX-02），只给可复现命令，不虚构标识与计数口径。
3. **未把真实项目名／绝对路径写入 `PROFILE_ID` 或 §5.3 契约字段**：OQ-KX-02 折中方案，真实身份落在实例层扩展字段；用户「实战 Profile 必须写真实值到契约字段」的诉求部分未满足（总览 §11.2 已知偏离 3）。
4. **未改写 §5.2 P10 缺省口径的原文**：只对适用条件作澄清登记；若 QA 判定须走缺省，须经主理人转 PM 重开 AC。
5. **未跑任何构建／单测／真机、未执行 `qc/shot.sh`／`qc/final_suite.py`**：本次为规范文档增量，不改 App 源码、不出包、不换 keystore。
6. **未代 QA 下 `AC-V2-004/016` 影响结论**：本件只引用，不预下结论（DA-F-T06）。
7. **本次汇编产物确有 6 行纯新增 diff**（README §0 1 行、§6 4 行、模板库第一部分 1 行），逐行登记于总览；制度条款正文确为 0 行改动。两者都如实登记，不使用粉饰性表述。

---

## 8. 本章检查清单

- [ ] 11 个槽位字段名与 `chapters/05` §5.3 契约模板逐字一致；`PROFILE_ID`／`PROFILE_VERSION`／`BASELINE_REF`／`OWNER` 齐备
- [ ] `FIELD_BINDING`（T-FIELD/T-GRAPH/DA-FIELD）／`FALLBACK_REF`（RO-1~4 挂接）／`DA-V2`／`DECLARATION` 齐备，`DECLARATION` 沿用 §5.3 原句
- [ ] `PROFILE_ID` 为中性类别代号 `ANDROID-COMPOSE-01@v2.1`；真实项目名与绝对路径只在 5 个扩展字段
- [ ] 5 个扩展字段齐备：`PROJECT_REAL_NAME`／`PROJECT_ROOT`／`PROJECT_VERSION_ANCHOR`／`PROJECT_BASELINE_TRUTH`／`P10_DIVERGENCE_REF`
- [ ] P01–P11 共 11 项真实填值，P05／P07 用 §6 实锤结论（无 version catalog／无独立风格文件）
- [ ] P10 填真实值、不走 RO-4；RO-4 未触发、不新增 `DA-V2`、不改 §5.2/§5.3 原文
- [ ] 取证以 `过程记录/14` §2 为唯一真值；`qc/live.sh`／`qc/shots/` 只作证伪登记，未写作存在路径
- [ ] 未核实项标 `NOT VERIFIED` 且带可复现命令；无编造行号／数值／哈希
- [ ] 基座编号只引用不重排；唯一变更白名单 `CHG-KX-01~07` 未新增
- [ ] Mermaid 图标注【项目实例层示意，非固定值】；三层单向依赖、基座层无引用 Profile 取值的出边
- [ ] 「本规范没做到什么」≥3 条，无粉饰性表述；6 行新增 diff 与制度正文 0 行改动两者均如实写明
