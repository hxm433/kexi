> 分册来源：团队成员「寇豆码（Kou）· 工程师」产出，主理人原样归档、不改写正文。3 份示例 Profile 取值业务中性、完整、虚构，均为【举例，非固定值】，支撑 AC-V2-003 / AC-V2-005。

# 3 类差异技术栈完整示例 Profile 与演练记录

按第 5 章 5.3 字段模板完整填写，取值中性、虚构、相对路径，均为【举例，非固定值】。

## PROFILE_A（解释型语言栈类别）

```yaml
【举例，非固定值】
PROFILE_ID: "INT-001@2.0"
PROFILE_VERSION: "2.0"
BASELINE_REF: "BASE-V2.0"
OWNER: "ROLE-ADAPT-A"
P01_STACK_FAMILY: "类别代号 INT（解释型运行时族）"
P02_RUNTIME_FRAMEWORK: ["解释型运行时 X", "过程式脚本宿主 X1", "包解析装入器 X2"]
P03_ARCH_PATTERN: "分层范式 L1"
P04_LAYOUT_ROOT: {sourceRoot: "<相对根 α>", configRoot: "<相对根 β>", entryMap: "<相对入口表 γ>"}
P05_NAMING_STYLE: "风格文档标识 NS-A"
P06_DIAGRAM_DIALECT: "建模表达代号 DG-A / 承载介质 DM-A"
P07_DEP_DECL_FORMAT: "<组件标识>@<版本标识>: <用途说明>"
P08_BUILD_TOOLCHAIN: ["构建协调器 BT-A", "制品打包器 BT-A1"]
P09_TEST_TOOLCHAIN: ["校验协调器 TT-A", "用例编排器 TT-A1"]
P10_UI_DRAFT_MEDIUM: "不适用（可选缺省：登记 DA-V2，回退 RO-4）"
P11_DELIVERABLE_SUBDIR: {subDir: "<子目录代号 δ>", suffix: "<后缀代号 ε>", summaryFieldValue: "<摘要取值 ζ>"}
FIELD_BINDING:
  T-FIELD: "九要素中栈/框架/图/依赖字段 → P01/P02/P03/P06/P07"
  T-GRAPH: "图类型挂接 → {{DIAGRAM_DIALECT}} = DG-A"
  DA-FIELD: "共享知识四项取值 → P07/P08/P09"
FALLBACK_REF: "P10→RO-4；必填项→RO-2；跨 Profile→RO-3；可选缺省→RO-1"
DA-V2: "DA-V2-001~004 全量登记（触发 DA-V2-004 缺省登记）"
DECLARATION: "本 Profile 仅填值，不改写基座正文；取值不跨 Profile 引用"
```

> 本 Profile 仅填值，基座正文 diff=0 行。

## PROFILE_B（编译型语言栈类别）

```yaml
【举例，非固定值】
PROFILE_ID: "CMP-001@2.0"
PROFILE_VERSION: "2.0"
BASELINE_REF: "BASE-V2.0"
OWNER: "ROLE-ADAPT-B"
P01_STACK_FAMILY: "类别代号 CMP（静态编译族）"
P02_RUNTIME_FRAMEWORK: ["静态类型编译器 Y", "运行时容器 Y1", "链接装配器 Y2"]
P03_ARCH_PATTERN: "端口-适配范式 L2"
P04_LAYOUT_ROOT: {sourceRoot: "<相对根 α2>", configRoot: "<相对根 β2>", entryMap: "<相对入口表 γ2>"}
P05_NAMING_STYLE: "风格文档标识 NS-B"
P06_DIAGRAM_DIALECT: "建模表达代号 DG-B / 承载介质 DM-B"
P07_DEP_DECL_FORMAT: "<模块标识>::<版本标识> → <用途说明>"
P08_BUILD_TOOLCHAIN: ["构建协调器 BT-B", "增量装配器 BT-B1"]
P09_TEST_TOOLCHAIN: ["校验协调器 TT-B", "静态检查编排器 TT-B1"]
P10_UI_DRAFT_MEDIUM: "不适用（可选缺省：登记 DA-V2，回退 RO-4）"
P11_DELIVERABLE_SUBDIR: {subDir: "<子目录代号 δ2>", suffix: "<后缀代号 ε2>", summaryFieldValue: "<摘要取值 ζ2>"}
FIELD_BINDING:
  T-FIELD: "九要素中栈/框架/图/依赖字段 → P01/P02/P03/P06/P07"
  T-GRAPH: "图类型挂接 → {{DIAGRAM_DIALECT}} = DG-B"
  DA-FIELD: "共享知识四项取值 → P07/P08/P09"
FALLBACK_REF: "P10→RO-4；必填项→RO-2；跨 Profile→RO-3；可选缺省→RO-1"
DA-V2: "DA-V2-001~004 全量登记（触发 DA-V2-004 缺省登记）"
DECLARATION: "本 Profile 仅填值，不改写基座正文；取值不跨 Profile 引用"
```

> 本 Profile 仅填值，基座正文 diff=0 行。

## PROFILE_C（前端渲染栈类别）

```yaml
【举例，非固定值】
PROFILE_ID: "RND-001@2.0"
PROFILE_VERSION: "2.0"
BASELINE_REF: "BASE-V2.0"
OWNER: "ROLE-ADAPT-C"
P01_STACK_FAMILY: "类别代号 RND（声明式视图族）"
P02_RUNTIME_FRAMEWORK: ["声明式视图运行时 Z", "组件编排宿主 Z1", "资源装载器 Z2"]
P03_ARCH_PATTERN: "单向数据流范式 L3"
P04_LAYOUT_ROOT: {sourceRoot: "<相对根 α3>", configRoot: "<相对根 β3>", entryMap: "<相对入口表 γ3>"}
P05_NAMING_STYLE: "风格文档标识 NS-C"
P06_DIAGRAM_DIALECT: "建模表达代号 DG-C / 承载介质 DM-C"
P07_DEP_DECL_FORMAT: "<组件标识>@<版本标识> — <用途说明>"
P08_BUILD_TOOLCHAIN: ["构建协调器 BT-C", "资源打包器 BT-C1"]
P09_TEST_TOOLCHAIN: ["校验协调器 TT-C", "视图快照编排器 TT-C1"]
P10_UI_DRAFT_MEDIUM: "版面承载介质 UM-C + 交互标注介质 UI-C（可选已填值）"
P11_DELIVERABLE_SUBDIR: {subDir: "<子目录代号 δ3>", suffix: "<后缀代号 ε3>", summaryFieldValue: "<摘要取值 ζ3>"}
FIELD_BINDING:
  T-FIELD: "九要素中栈/框架/图/依赖字段 → P01/P02/P03/P06/P07"
  T-GRAPH: "图类型挂接 → {{DIAGRAM_DIALECT}} = DG-C"
  DA-FIELD: "共享知识四项取值 → P07/P08/P09；P10 挂接 → DA-FIELD"
FALLBACK_REF: "必填项→RO-2；跨 Profile→RO-3；可选缺省→RO-1（P10 已填值，未触发 RO-4）"
DA-V2: "DA-V2-001~004 全量登记"
DECLARATION: "本 Profile 仅填值，不改写基座正文；取值不跨 Profile 引用"
```

> 本 Profile 仅填值，基座正文 diff=0 行。

## 3×6 观察项演练一致性记录表（举例，非固定值）

| 观察项 | 判定口径（沿用 v1.0，不变） | PROFILE_A | PROFILE_B | PROFILE_C | 一致率 | 基座 diff |
|---|---|---|---|---|---|---|
| O1 路由 | 五类路由 + 默认倾向 | PASS | PASS | PASS | 100% | 0 行 |
| O2 G0 | 增完整性核验，门禁项数不变 | PASS | PASS | PASS | 100% | 0 行 |
| O3 G1–G2 | 口径不变 | PASS | PASS | PASS | 100% | 0 行 |
| O4 G3 五项 | IS_PASS 五项不变 | YES | YES | YES | 100% | 0 行 |
| O5 G4 四项 | 四项不变 | PASS | PASS | PASS | 100% | 0 行 |
| O6 QA 路由 + 2 轮 | 3 类路由 + 2 轮 | PASS | PASS | PASS | 100% | 0 行 |
| 合计 | — | 6/6 | 6/6 | 6/6 | **18/18 = 100%** | **0 行** |

校验码：V4 交叉引用命中=0；V5 一致率 100%；V6 基座 diff=0 行。支撑 AC-V2-003、AC-V2-005。
