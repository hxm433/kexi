#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Kotlin 危险信号扫描器 —— 按《AI 编码问题解决方案手册》附录 E 的语义实现。

为什么需要它：官方 smell_scan.sh 的检查项全部写死 `--include='*.py'`，
对 Kotlin 项目（本仓库）完全不生效。直接跑它会得到「0 命中」，
那不是代码干净，是工具没覆盖 —— 属手册附录 D4 红线 1「无真实执行证据」。

本脚本只做「字面级信号」扫描，定位与官方脚本一致：
第一道网，约覆盖字面级危险的 60-70%，不能替代人工审查与变异测试。

用法:
    python qc/smell_scan_kt.py                # 扫 app/src/main/java
    python qc/smell_scan_kt.py <目录>
    python qc/smell_scan_kt.py --strict       # 有 fail 级命中则 exit 1
"""
import os
import re
import sys

ROOT = "app/src/main/java"
EXTS = (".kt",)

# ── 每个规则: (分类, 规则名, 正则, 是否 fail 级, 说明) ─────────────────────
RULES = [
    # E1 占位与假完成
    ("E1 占位", "TODO/FIXME/XXX/HACK",
     r'\b(TODO|FIXME|XXX|HACK)\b', "warn",
     "占位注释；带 (#123) 编号的可豁免"),
    ("E1 占位", "TODO 无编号",
     r'\b(TODO|FIXME)\b(?!\s*[\(:：]?\s*#?\d)', "warn",
     "建议跟踪到 issue"),
    ("E1 占位", "NotImplemented / TODO()",
     r'NotImplementedError|TODO\s*\(\s*\)', "fail",
     "未实现就交付"),
    ("E1 占位", "伪 mock 进生产",
     r'\b(fakeData|dummyData|sampleData)\b', "warn",
     "生产路径出现假数据"),

    # E2 错误处理
    ("E2 错误处理", "空 catch 块",
     r'catch\s*\([^)]*\)\s*\{\s*\}', "fail",
     "静默吞异常，用户与日志都无信号"),
    ("E2 错误处理", "catch 后只 println",
     r'catch\s*\([^)]*\)\s*\{[^}]*println', "warn",
     "只打印不记录"),
    ("E2 错误处理", "runCatching 无兜底",
     r'runCatching\s*\{', "info",
     "需人工确认是否有 onFailure/日志"),
    ("E2 错误处理", "catch Throwable",
     r'catch\s*\(\s*\w+\s*:\s*Throwable\s*\)', "warn",
     "捕获过宽，会连 Error 一起吞"),

    # E3 安全
    ("E3 安全", "硬编码密钥",
     r'(?i)\b(api[_-]?key|secret|token|password|passwd|pwd|credential)\b\s*[:=]\s*"[^"]{7,}"', "fail",
     "疑似硬编码凭据"),
    ("E3 安全", "弱哈希",
     r'(?i)\b(md5|sha1)\s*\(|MessageDigest\.getInstance\("(MD5|SHA-1)"', "fail",
     "弱哈希算法"),
    # 注意：AGSL 着色器里的 `content.eval(coord)` 是 GPU 采样指令，不是 JVM 反射。
    # 用负向后顾排除「对象成员调用」形态（`xxx.eval(`），只保留裸 eval/exec。
    ("E3 安全", "危险反序列化",
     r'(?<![.\w])eval\s*\(|(?<![.\w])exec\s*\(|ObjectInputStream', "fail",
     "任意代码执行风险（AGSL 的 object.eval() 已排除）"),
    ("E3 安全", "敏感信息入日志",
     r'(?i)(Log\.[dwei]|println)\s*\([^)]*\b(phone|idCard|cardNo|password|token|secret)\b', "fail",
     "敏感字段进日志"),
    ("E3 安全", "关闭证书校验",
     r'verify\s*=\s*false|InsecureRequestWarning|_create_unverified|checkServerTrusted', "fail",
     "TLS 校验被绕过"),

    # E4 并发与异步
    ("E4 并发", "协程内阻塞调用",
     r'runBlocking\s*\{', "info",
     "需确认不在主线程/Binder 关键路径"),
    ("E4 并发", "GlobalScope",
     r'\bGlobalScope\b', "fail",
     "脱离结构化并发，无法取消"),
    ("E4 并发", "无界线程池",
     r'Executors\.newCachedThreadPool|ThreadPoolExecutor\(', "warn",
     "未指定上限"),

    # E5 性能
    ("E5 性能", "循环内数据库查询",
     r'for\s*\([^)]*\)\s*\{[^}]{0,300}?\.(query|find|get)\s*\(', "warn",
     "疑似 N+1"),
    ("E5 性能", "循环内字符串拼接",
     r'for\s*\([^)]*\)\s*\{[^}]{0,200}?\b\w+\s*\+=\s*"', "warn",
     "应使用 StringBuilder"),
    # Room 的 @Query("SELECT * FROM ...") 必须返回全列才能映射实体，
    # 这里的「*」不是「多余列」而是必需；扫到只作 info 提示。
    ("E5 性能", "SELECT *",
     r'SELECT\s+\*', "info",
     "Room @Query 中属正常；原生 SQL 拼接时需复核"),

    # E6 工程质量
    ("E6 工程质量", "println 输出",
     r'(?<!Log\.)\bprintln\s*\(', "warn",
     "应使用 Log"),
    ("E6 工程质量", "System.out",
     r'System\.out\.print', "warn",
     "应使用 Log"),
    ("E6 工程质量", "硬编码 IP",
     r'\b\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}\b', "fail",
     "硬编码地址"),
    ("E6 工程质量", "硬编码本机地址",
     r'localhost:|127\.0\.0\.1', "warn",
     "环境假设"),
    ("E6 工程质量", "硬编码 Windows 路径",
     r'"[A-Za-z]:\\\\', "fail",
     "绝对本地路径"),
    ("E6 工程质量", "无时区时间",
     r'LocalDateTime\.now\(\)|LocalDate\.now\(\)|Calendar\.getInstance\(\)', "info",
     "需确认时区语义明确"),
    ("E6 工程质量", "跳过测试",
     r'@Ignore|@Disabled|Assumptions\.assumeTrue', "fail",
     "测试被跳过"),
    ("E6 工程质量", "自证断言",
     r'assertTrue\s*\(\s*true\s*\)|assertTrue\s*\(\s*"[^"]*"\s*,\s*true\s*\)', "fail",
     "永远通过的断言"),

    # E8 归一化缺陷
    ("E8 归一化", "校验强转值但返回原值",
     r'\.(test|matches|find)\s*\(\s*(String|str)\s*\(', "fail",
     "校验的表达式与返回值不是同一个"),

    # E9 数据与环境假设
    ("E9 环境假设", "硬编码尺寸/数量上限",
     r'\bconst\s+val\s+\w*(MAX|LIMIT|CAP)\w*\s*=\s*\d+', "info",
     "需确认上限有依据"),

    # E10 事务与幂等（手册第 19 条）
    ("E10 事务", "withTransaction 内含 IO",
     r'withTransaction\s*\{[^}]{0,400}?(FileOutputStream|openInputStream|HttpURLConnection|URL\()', "fail",
     "事务内做外部 IO"),
]

# 允许的行内豁免（与官方 TODO(#123) 白名单同构）
ALLOW = [
    r'TODO\(\s*#\d+\s*\)',          # 带 issue 编号
]


def strip_agsl_strings(text):
    """把 Kotlin 三引号原始字符串（AGSL 着色器源码）替换为占位，
    避免把 GPU 着色器语法当成 JVM 代码扫描。
    返回 (处理后的文本, 被屏蔽的行号集合)。"""
    masked = []
    lines = text.split("\n")
    in_raw = False
    for i, line in enumerate(lines, 1):
        if '"""' in line:
            # 同一行开启又结束（单行原始串）
            if line.count('"""') >= 2 and not in_raw:
                masked.append("")
                continue
            in_raw = not in_raw
            masked.append("")
            continue
        if in_raw:
            masked.append("")
        else:
            masked.append(line)
    return "\n".join(masked), set(range(1, len(lines) + 1))


def iter_files(root):
    for dirpath, _, files in os.walk(root):
        for fn in files:
            if fn.endswith(EXTS):
                yield os.path.join(dirpath, fn)


def allowed(line):
    return any(re.search(p, line) for p in ALLOW)


def has_cancel_guard(lines, idx):
    """检查某个 catch 之前 6 行内是否有 CancellationException 分支。
    Kotlin 里「先 catch 取消、再 catch Throwable」是标准写法，
    此时 catch(Throwable) 已安全，不应再算作「捕获过宽」。"""
    lo = max(0, idx - 7)
    for k in range(lo, idx):
        if "CancellationException" in lines[k] and "catch" in lines[k]:
            return True
    return False


def scan(root, strict=False):
    hits = []
    nfiles = 0
    for path in iter_files(root):
        nfiles += 1
        rel = path.replace("\\\\", "/").replace(os.sep, "/")
        try:
            lines = open(path, encoding="utf-8", errors="replace").read().split("\n")
        except OSError:
            continue
        raw = "\n".join(lines)
        masked_text, _ = strip_agsl_strings(raw)
        lines = masked_text.split("\n")
        for cat, name, pat, level, desc in RULES:
            # 单行匹配
            rx = re.compile(pat)
            for i, line in enumerate(lines, 1):
                if rx.search(line):
                    if allowed(line):
                        continue
                    if name == "catch Throwable" and has_cancel_guard(lines, i - 1):
                        continue
                    # 注释行不算命中
                    stripped = line.strip()
                    if stripped.startswith("*") or stripped.startswith("//"):
                        continue
                    hits.append((level, cat, name, rel, i, line.strip()[:100], desc))
    return nfiles, hits


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    strict = "--strict" in sys.argv
    root = args[0] if args else ROOT
    if not os.path.isdir(root):
        print("目录不存在: %s" % root)
        return 2

    nfiles, hits = scan(root, strict)
    print("Kotlin 危险信号扫描 | %s | 文件数 %d" % (root, nfiles))
    print("=" * 78)

    if not hits:
        print("本次共命中 0 条信号。")
        print("注意：本脚本覆盖字面级信号，不能据此断言代码无问题。")
        return 0

    order = {"fail": 0, "warn": 1, "info": 2}
    hits.sort(key=lambda h: (order[h[0]], h[1], h[3], h[4]))
    counts = {"fail": 0, "warn": 0, "info": 0}
    cur = None
    for level, cat, name, rel, ln, code, desc in hits:
        counts[level] += 1
        if cat != cur:
            print("\n[%s]" % cat)
            cur = cat
        short = rel.replace("app/src/main/java/com/kexi/timetable/", "")
        print("  %-4s %-26s %s:%d" % (level.upper(), name, short, ln))
        print("       %s" % code)
        print("       → %s" % desc)

    print("\n" + "=" * 78)
    print("合计: FAIL %d / WARN %d / INFO %d" % (counts["fail"], counts["warn"], counts["info"]))
    print("全部命中项均为「信号」而非「判决」，须人工逐条确认。")

    if strict and counts["fail"] > 0:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())