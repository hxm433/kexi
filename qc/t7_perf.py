#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""性能：gfxinfo 帧统计（滚动 / 拖动 / 开合设置 / 切页）。"""
import re, sys, time
sys.path.insert(0, "qc")
import harness as h

OUT = "qc/results"


def gfx_reset():
    h.sh(["shell", "dumpsys", "gfxinfo", h.PKG, "reset"])


def gfx_stats(tag):
    out = h.sh(["shell", "dumpsys", "gfxinfo", h.PKG])
    def grab(key, n=1):
        m = re.search(key + r"[^\n]*", out)
        return m.group(0).strip() if m else ""
    total = grab("Total frames rendered")
    janky = grab("Janky frames")
    p50 = re.search(r"50th percentile: (\d+)ms", out)
    p90 = re.search(r"90th percentile: (\d+)ms", out)
    p95 = re.search(r"95th percentile: (\d+)ms", out)
    p99 = re.search(r"99th percentile: (\d+)ms", out)
    slow = re.search(r"Number Slow UI thread: (\d+)", out)
    missed = re.search(r"Number Missed Vsync: (\d+)", out)
    print(f"  [{tag}] {total} | {janky}")
    print(f"        p50={p50 and p50.group(1)} p90={p90 and p90.group(1)} "
          f"p95={p95 and p95.group(1)} p99={p99 and p99.group(1)} "
          f"slowUI={slow and slow.group(1)} missedVsync={missed and missed.group(1)}")
    return {"tag": tag, "total": total, "janky": janky,
            "p50": p50 and int(p50.group(1)), "p90": p90 and int(p90.group(1)),
            "p95": p95 and int(p95.group(1)), "p99": p99 and int(p99.group(1)),
            "slowUI": slow and int(slow.group(1)), "missedVsync": missed and int(missed.group(1))}


def main():
    h.boot()
    h.sh(["shell", "am", "force-stop", h.PKG]); time.sleep(0.8)
    h.sh(["shell", "am", "start", "-n", f"{h.PKG}/.MainActivity"]); time.sleep(2.5)
    ns = h.nodes(h.dump())
    n = h.find(ns, "周视图")
    c = h.clickable_for(ns, n); h.tap_xy(c["cx"], c["cy"]); time.sleep(2.0)

    res = []
    # 1) 周视图滚动 12 次
    gfx_reset()
    for i in range(12):
        h.swipe(540, 1700, 540, 900, 240)
        time.sleep(0.12)
        h.swipe(540, 900, 540, 1700, 240)
        time.sleep(0.12)
    time.sleep(1.0)
    res.append(gfx_stats("周视图滚动 24 次"))

    # 2) 设置开合 5 次
    gfx_reset()
    for i in range(5):
        h.tap_xy(1007, 143); time.sleep(1.0)
        h.sh(["shell", "input", "keyevent", "4"]); time.sleep(1.0)
    time.sleep(0.8)
    res.append(gfx_stats("设置开合 5 次"))

    # 3) 切 tab 6 次
    gfx_reset()
    for i in range(6):
        n = h.find(h.nodes(h.dump()), "今天")
        if n:
            cc = h.clickable_for(h.nodes(h.dump()), n); h.tap_xy(cc["cx"], cc["cy"])
        time.sleep(0.9)
        n = h.find(h.nodes(h.dump()), "周视图")
        if n:
            cc = h.clickable_for(h.nodes(h.dump()), n); h.tap_xy(cc["cx"], cc["cy"])
        time.sleep(0.9)
    res.append(gfx_stats("切 tab 12 次"))

    import json
    from pathlib import Path
    Path(OUT).mkdir(parents=True, exist_ok=True)
    (Path(OUT) / "perf.json").write_text(json.dumps(res, ensure_ascii=False, indent=1), encoding="utf-8")
    print("saved qc/results/perf.json")


if __name__ == "__main__":
    main()
