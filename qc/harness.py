#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""课隙 UI 自动化测试底座：一次 adb server，批量操作，逐步留痕。

设计原则（踩过的坑）：
- adb 每个新 shell 都会重启 server，紧接着 install 会 device offline 静默失败
  → 所有动作在同一个进程里做，且带重试。
- Compose 的文字节点本身不可点，要找**最近的可点击祖先**，否则点空。
- 截图存 qc/shots/<case>/<step>.png，同时记 sha1，用哈希判断「点了有没有反应」。
"""
import hashlib
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SHOTS = ROOT / "qc" / "shots"
SHOTS.mkdir(parents=True, exist_ok=True)

ADB = r"C:/Users/hxm/AppData/Local/Android/Sdk/platform-tools/adb.exe"
DEV = ["-s", "emulator-5554"]
PKG = "com.kexi.timetable"
os.environ["MSYS_NO_PATHCONV"] = "1"

_events = []


def log(msg):
    print(msg, flush=True)


def sh(args, retries=3, binary=False):
    for attempt in range(retries):
        r = subprocess.run([ADB] + DEV + args, capture_output=True,
                           text=not binary, encoding=None if binary else "utf-8",
                           errors=None if binary else "replace")
        if binary:
            if r.returncode == 0 and r.stdout:
                return r.stdout
        else:
            out = (r.stdout or "") + (r.stderr or "")
            if "offline" in out or "device '" in out or "daemon not running" in out:
                subprocess.run([ADB, "start-server"], capture_output=True)
                time.sleep(1)
                continue
            return out
    return b"" if binary else ""


def boot():
    subprocess.run([ADB, "start-server"], capture_output=True)
    for _ in range(30):
        r = subprocess.run([ADB] + DEV + ["shell", "echo", "ok"],
                           capture_output=True, text=True)
        if "ok" in (r.stdout or ""):
            return True
        time.sleep(1)
    return False


# ---------------- 界面层级 ----------------

def dump():
    for _ in range(3):
        out = sh(["shell", "uiautomator", "dump", "/sdcard/ui.xml"])
        if "dumped" in out or "UI hierchary" in out:
            break
        time.sleep(0.4)
    xml = sh(["shell", "cat", "/sdcard/ui.xml"])
    i = xml.find("<?xml")
    if i < 0:
        return None
    xml = xml[i:]
    j = xml.rfind("</hierarchy>")
    if j < 0:
        return None
    try:
        return ET.fromstring(xml[: j + len("</hierarchy>")])
    except ET.ParseError:
        return None


def nodes(root):
    out = []
    if root is None:
        return out
    for n in root.iter("node"):
        b = n.get("bounds") or ""
        m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", b)
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        if x2 <= x1 or y2 <= y1:
            continue
        out.append({
            "text": n.get("text") or "",
            "desc": n.get("content-desc") or "",
            "cls": (n.get("class") or "").split(".")[-1],
            "clickable": n.get("clickable") == "true",
            "enabled": n.get("enabled") != "false",
            "selected": n.get("selected") == "true",
            "checked": n.get("checked") == "true",
            "x1": x1, "y1": y1, "x2": x2, "y2": y2,
            "cx": (x1 + x2) // 2, "cy": (y1 + y2) // 2,
            "area": (x2 - x1) * (y2 - y1),
        })
    return out


def label(n):
    return n["text"] or n["desc"]


def find(ns, target, nth=1):
    hits = [n for n in ns if target in n["text"] or target in n["desc"]]
    if len(hits) < nth:
        return None
    return hits[nth - 1]


def clickable_for(ns, n):
    """Compose 里文字节点不可点：找包含它中心点的最小可点击祖先。"""
    if n["clickable"]:
        return n
    cands = [c for c in ns if c["clickable"] and c is not n
             and c["x1"] <= n["cx"] <= c["x2"] and c["y1"] <= n["cy"] <= c["y2"]]
    if not cands:
        return n
    cands.sort(key=lambda c: c["area"])
    return cands[0]


def to_main_display():
    """把 app 的 task 拉回主屏（display 0）。

    mumu 会为每次新启动的 Activity 新建一块副屏（display 2/3/4…），而
    screencap / input / uiautomator 默认都只作用于 display 0。不拉回来的话
    点击和截图全打在主屏桌面上 —— 表现为「4.1~4.9 全部找不到课程/点空」，
    实际每一条都是假失败（2026-11-28 实测，display 17/18 上的 app 完全正常）。
    返回是否做过移动。
    """
    out = sh(["shell", "am", "stack", "list"])
    # 按 RootTask 切块，找含本包的 task，再取它所在 display
    for block in re.split(r"(?=RootTask id=)", out):
        if PKG not in block:
            continue
        m = re.search(r"RootTask id=(\d+).*?displayId=(\d+)", block, re.S)
        if m and m.group(2) != "0":
            sh(["shell", "am", "display", "move-stack", m.group(1), "0"])
            time.sleep(1.2)
            return True
    return False


def collapse_statusbar():
    """收起系统通知栏/快捷面板。

    顶部点击（y≈143）一旦把它拉下来，后续所有点击都被它吃掉，
    且 force-stop 应用不会关闭它。每轮启动前必须清。
    """
    sh(["shell", "cmd", "statusbar", "collapse"])


def start_app(args=None):
    """启动 app，并保证它落在主屏；返回是否发生过跨屏移动。"""
    collapse_statusbar()
    sh(["shell", "am", "start", "-n", f"{PKG}/.MainActivity"] + (args or []))
    time.sleep(2.4)
    return to_main_display()


def tap_xy(x, y):
    sh(["shell", "input", "tap", str(x), str(y)])


def swipe(x1, y1, x2, y2, ms=300):
    sh(["shell", "input", "swipe", str(x1), str(y1), str(x2), str(y2), str(ms)])


# ---------------- 截图 / 留痕 ----------------

def shot(name):
    data = sh(["exec-out", "screencap", "-p"], binary=True)
    if not data:
        return None, None
    p = SHOTS / f"{name}.png"
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(data)
    return str(p), hashlib.sha1(data).hexdigest()[:12]


class Case:
    """一个测试用例：记录每一步的动作、界面文字、截图哈希。"""

    def __init__(self, name):
        self.name = name
        self.steps = []
        self.problems = []

    def mark(self, action, note=""):
        path, h = shot(f"{self.name}/{len(self.steps):02d}_{re.sub(r'[^0-9A-Za-z一-龥]', '_', action)[:24]}")
        ns = nodes(dump())
        texts = [label(n) for n in ns if label(n)]
        step = {"action": action, "note": note, "shot": path, "hash": h,
                "texts": texts[:80], "n_nodes": len(ns)}
        self.steps.append(step)
        log(f"  [{self.name}] {action} {note}  hash={h} n={len(ns)}")
        return step

    def problem(self, severity, title, detail=""):
        self.problems.append({"case": self.name, "severity": severity,
                              "title": title, "detail": detail})
        log(f"  !! {severity} {title} {detail}")

    def changed_since(self, prev):
        return prev and prev["hash"] and self.steps and self.steps[-1]["hash"] != prev["hash"]

    def save(self, outdir):
        p = Path(outdir) / f"{self.name}.json"
        p.write_text(json.dumps({"case": self.name, "steps": self.steps,
                                 "problems": self.problems},
                                ensure_ascii=False, indent=1), encoding="utf-8")
        return p


def main():
    if not boot():
        log("NO DEVICE")
        sys.exit(1)
    cmd = sys.argv[1] if len(sys.argv) > 1 else "texts"
    ns = nodes(dump())
    if cmd == "texts":
        for n in ns:
            if label(n):
                print(f"{label(n)!r:46s} [{n['x1']},{n['y1']}][{n['x2']},{n['y2']}] "
                      f"click={n['clickable']} sel={n['selected']}")
    elif cmd == "tap":
        t = sys.argv[2]
        n = find(ns, t)
        if not n:
            print("NOT FOUND", t)
            sys.exit(2)
        c = clickable_for(ns, n)
        print(f"tap {t!r} -> ({c['cx']},{c['cy']}) clickable={c['clickable']}")
        tap_xy(c["cx"], c["cy"])
    elif cmd == "shot":
        print(shot(sys.argv[2] if len(sys.argv) > 2 else "adhoc"))


if __name__ == "__main__":
    main()
