#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""精确复现：设置页打开时，底层课表头部是否可点（点击穿透）。"""
import sys, time
sys.path.insert(0, "qc")
import harness as h


def show(tag):
    p, hh = h.shot(f"qc/shots/adhoc/{tag}")
    ns = h.nodes(h.dump())
    print(f"[{tag}] nodes={len(ns)} hash={hh}")
    print("   texts:", " | ".join(h.label(n) for n in ns)[:260])
    return ns


h.boot()
h.sh(["shell", "am", "force-stop", h.PKG]); time.sleep(0.5)
h.sh(["shell", "am", "start", "-n", f"{h.PKG}/.MainActivity"]); time.sleep(2.2)
ns = show("s0_launch")

# 进周视图
n = h.find(ns, "周视图")
if n:
    c = h.clickable_for(ns, n); h.tap_xy(c["cx"], c["cy"]); time.sleep(1.2)
ns = show("s1_week")

# 点齿轮
n = h.find(ns, "设置")
print("  gear node:", n and (n["x1"], n["y1"], n["x2"], n["y2"]))
c = h.clickable_for(ns, n); print("  gear clickable at", c["cx"], c["cy"])
h.tap_xy(c["cx"], c["cy"]); time.sleep(1.4)
ns = show("s2_settings")

# 在「第 3 周」胶囊的坐标上点一下（设置页已盖住）
n = h.find(ns, "第 3 周")
print("  capsule node in settings tree:", n and (n["cx"], n["cy"]))
if n:
    h.tap_xy(n["cx"], n["cy"]); time.sleep(1.2)
    ns = show("s3_tap_through")
