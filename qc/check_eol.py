#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
行尾一致性守卫 —— 防止 CRLF 再次混进仓库。

## 为什么需要

本仓库曾**没有** `.gitattributes`，行尾完全依赖每个人的本地 `core.autocrlf`。
后果：同一份代码在不同机器上检出得到不同行尾；一旦有人在 `autocrlf=false`
的机器上提交，CRLF 就会真的进 index，之后所有人的 diff 都被行尾噪声淹没 ——
真正的代码改动淹没在几万行「伪改动」里，review 直接失效。

`.gitattributes` 固化了策略（index 一律 LF，仅 `.bat`/`.cmd`/`.ps1` 允许 CRLF），
但配置只约束「以后」，不阻止「已经混进去的」和「绕过 git 直接改文件的」。
本脚本是最后一道检查。

## 用法

    python qc/check_eol.py            # 报告
    python qc/check_eol.py --strict   # 有违规即 exit 1（用于 pre-commit / CI）

## 判定规则

| 文件类型 | 允许的行尾 | 依据 |
|---|---|---|
| `*.bat` `*.cmd` `*.ps1` | CRLF | cmd.exe 对 LF 结尾的批处理会解析异常 |
| 其余文本文件 | LF | 跨平台一致，避免 diff 噪声 |
| 二进制文件 | 不检查 | 行尾概念不适用 |
| 混合行尾（同一文件内既有 CRLF 又有 LF） | 一律违规 | 这是最糟的形态，任何工具都无法稳定处理 |
"""
import os
import subprocess
import sys

BINARY_EXT = {
    ".png", ".jpg", ".jpeg", ".webp", ".gif", ".ico",
    ".ttf", ".otf", ".woff", ".woff2",
    ".jar", ".apk", ".aab", ".zip", ".so",
    ".jks", ".keystore",
}
CRLF_ALLOWED = {".bat", ".cmd", ".ps1"}


def list_tracked():
    out = subprocess.run(
        ["git", "ls-files"], capture_output=True, text=True, errors="replace"
    ).stdout
    return [p for p in out.split("\n") if p.strip()]


def analyze(path):
    """返回 (状态, crlf 数, lf 数)。状态 ∈ {lf, crlf, mixed, binary, missing}"""
    if not os.path.isfile(path):
        return "missing", 0, 0
    ext = os.path.splitext(path)[1].lower()
    if ext in BINARY_EXT:
        return "binary", 0, 0
    raw = open(path, "rb").read()
    # 含 NUL 字节的按二进制处理（兜住扩展名未列出的情况）
    if b"\x00" in raw:
        return "binary", 0, 0
    crlf = raw.count(b"\r\n")
    lf = raw.count(b"\n") - crlf
    if crlf and lf:
        return "mixed", crlf, lf
    if crlf:
        return "crlf", crlf, lf
    return "lf", crlf, lf


def main():
    strict = "--strict" in sys.argv
    files = list_tracked()
    violations = []
    stats = {"lf": 0, "crlf": 0, "binary": 0, "missing": 0}

    for p in files:
        state, crlf, lf = analyze(p)
        stats[state] = stats.get(state, 0) + 1
        ext = os.path.splitext(p)[1].lower()

        if state in ("binary", "missing", "lf"):
            continue
        if state == "mixed":
            violations.append((p, "混合行尾", "CRLF %d 行 / LF %d 行" % (crlf, lf)))
            continue
        # state == "crlf"
        if ext not in CRLF_ALLOWED:
            violations.append((p, "CRLF 不应出现在该类型", "%d 行 CRLF" % crlf))

    print("行尾一致性检查 | %d 个受跟踪文件" % len(files))
    print("  LF %d / CRLF %d / 二进制 %d" % (stats["lf"], stats["crlf"], stats["binary"]))
    print("=" * 70)

    if not violations:
        print("未发现违规。")
        print("提示：本检查只看工作区。仓库 index 侧请用 `git ls-files --eol` 交叉确认。")
        return 0

    for p, kind, detail in violations:
        print("  违规  %-50s %s（%s）" % (p, kind, detail))
    print("\n合计 %d 处。" % len(violations))
    print("修复：确认 .gitattributes 规则后，用 `git add --renormalize .` 重算 index，")
    print("      并把工作区文件的行尾统一（仅 .bat/.cmd/.ps1 保留 CRLF）。")

    if strict:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())