#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""4.13 导入冲突预标注 + 一键跳过（v1.7 新增）。

流程：
  1. 清库 → 导入 01_jiaowu_rowspan.html（允许重叠，作为「已有课表」）
  2. 分享两门课：一门与「高等数学(上)」周一 1-2 冲突，一门周二 9-10 不冲突
  3. 校对页必须直接标出冲突，并出现「跳过冲突」
  4. 点「跳过冲突」→ 冲突项取消勾选，剩 1 门
  5. 确认导入 → 库里只有新课程，没有冲突课程

用法：python qc/t9_conflict_skip.py
"""
import json
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "qc"))
import harness as h  # noqa: E402

DEBUG_APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
OUT = ROOT / "qc/results/t9_conflict_skip.json"


def texts():
    return " | ".join(h.label(n) for n in h.nodes(h.dump()) if h.label(n))


def tap_text(target, wait=1.2):
    ns = h.nodes(h.dump())
    n = h.find(ns, target)
    if not n:
        return None
    c = h.clickable_for(ns, n)
    h.tap_xy(c["cx"], c["cy"])
    time.sleep(wait)
    return c


def dismiss_permission_dialog():
    ns = h.nodes(h.dump())
    for label in ("Allow", "允许"):
        hits = [n for n in ns if h.label(n).strip() == label]
        if hits:
            c = h.clickable_for(ns, hits[0])
            h.tap_xy(c["cx"], c["cy"])
            time.sleep(1.2)
            return True
    return False


def main():
    steps = []
    problems = []

    def check(ok, title, detail=""):
        steps.append({"ok": bool(ok), "title": title, "detail": detail})
        print(f"{'PASS' if ok else 'FAIL'}  {title}  {detail}", flush=True)
        if not ok:
            problems.append(title)

    if not h.boot():
        print("NO DEVICE")
        return 1

    print("install debug apk", flush=True)
    out = h.sh(["install", "-r", str(DEBUG_APK)])
    check("Success" in out, "安装 debug 包", out.strip().splitlines()[-1] if out.strip() else "")
    h.sh(["shell", "pm", "clear", h.PKG])
    h.sh(["shell", "am", "start", "-n", f"{h.PKG}/.MainActivity"])
    time.sleep(3.0)
    dismiss_permission_dialog()

    h.sh(["shell", "am", "broadcast", "-a", "com.kexi.timetable.DEBUG_IMPORT",
          "-n", f"{h.PKG}/.debug.DebugImportReceiver", "--es", "action", "reset"])
    time.sleep(1.5)
    h.sh(["shell", "am", "broadcast", "-a", "com.kexi.timetable.DEBUG_IMPORT",
          "-n", f"{h.PKG}/.debug.DebugImportReceiver",
          "--es", "action", "import", "--es", "asset", "fixtures/01_jiaowu_rowspan.html"])
    time.sleep(4.0)

    payload = "$'ConflictCourse|T|R|1|1|2|1-16\\nNewCourse|T|R|2|9|10|1-16'"
    h.sh(["shell", "am", "start", "-a", "android.intent.action.SEND", "-t", "text/plain",
          "--es", "android.intent.extra.TEXT", payload,
          "-n", f"{h.PKG}/.MainActivity"])
    time.sleep(3.5)

    t = texts()
    check("跳过冲突" in t, "校对页出现「跳过冲突」", t[:160])
    check("个时段与现有课表或本批其他条目冲突" in t, "校对页常驻冲突提示", t[:160])
    check("与「高等数学(上)」" in t, "冲突行点名校内已有课程", t[:160])

    tap_text("跳过冲突", wait=1.5)
    t = texts()
    check("跳过冲突" not in t, "跳过后冲突入口消失", t[:160])
    check("已选 1 个" in t, "只剩 1 个时段被勾选", t[:160])

    tap_text("确认导入", wait=4.0)
    h.sh(["shell", "logcat", "-c"])
    h.sh(["shell", "am", "broadcast", "-a", "com.kexi.timetable.DEBUG_IMPORT",
          "-n", f"{h.PKG}/.debug.DebugImportReceiver", "--es", "action", "dump"])
    time.sleep(2.5)
    log = h.sh(["logcat", "-d", "-s", "KEXI_IMPORT"])
    lines = [l.split("KEXI_IMPORT: ", 1)[-1].strip() for l in log.splitlines() if "DUMP start" in l or " · " in l]
    joined = "\n".join(lines)
    check("NewCourse" in joined, "不冲突的课程已落库", joined[:200])
    check("ConflictCourse" not in joined, "冲突课程没有落库", joined[:200])

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({"steps": steps, "problems": problems}, ensure_ascii=False, indent=1),
                   encoding="utf-8")
    print(f"\n{len(steps) - len(problems)}/{len(steps)} 通过 -> {OUT}", flush=True)
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())
