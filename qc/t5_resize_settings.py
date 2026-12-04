#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用例 C：边缘缩放 + 设置页控件（开关 / 主题 / 折叠 / 滚轮）。"""
import sys, time
sys.path.insert(0, "qc")
import harness as h

OUT = "qc/results"


def tap(ns, target, nth=1, wait=1.1):
    n = h.find(ns, target, nth)
    if not n:
        return None
    c = h.clickable_for(ns, n)
    h.tap_xy(c["cx"], c["cy"])
    time.sleep(wait)
    return c


def texts(ns):
    return " | ".join(h.label(n) for n in ns)


def dump_courses(match):
    h.sh(["shell", "logcat", "-c"])
    h.sh(["shell", "am", "broadcast", "-a", "com.kexi.timetable.DEBUG_IMPORT",
          "-n", f"{h.PKG}/.debug.DebugImportReceiver", "--es", "action", "dump"])
    time.sleep(2.5)
    out = h.sh(["logcat", "-d", "-s", "KEXI_IMPORT"])
    return [l.split("KEXI_IMPORT: ", 1)[-1] for l in out.splitlines() if match in l]


def main():
    h.boot()
    c = h.Case("C_resize_settings")
    h.sh(["shell", "am", "force-stop", h.PKG]); time.sleep(0.8)
    h.sh(["shell", "am", "start", "-n", f"{h.PKG}/.MainActivity"]); time.sleep(2.4)
    ns = h.nodes(h.dump())
    tap(ns, "周视图")
    ns = h.nodes(h.dump())

    # --- 边缘缩放：把「计算机网络」底边往下拖一节
    before = dump_courses("计算机网络")
    t = h.find(ns, "计算机网络")
    if t:
        x, y = t["cx"], t["y2"] - 8
        print("  resize from", x, y, "block", t["y1"], t["y2"])
        h.sh(["shell", "input", "motionevent", "DOWN", str(x), str(y)])
        time.sleep(0.5)
        for i in range(1, 7):
            h.sh(["shell", "input", "motionevent", "MOVE", str(x), str(y + 168 * i // 6)])
            time.sleep(0.08)
        h.sh(["shell", "input", "motionevent", "UP", str(x), str(y + 168)])
        time.sleep(1.6)
        c.mark("resize", f"bottom {y} +168")
    after = dump_courses("计算机网络")
    c.mark("resize_result", f"{before} -> {after}")
    if before == after:
        c.problem("P2", "拖课程块底边没有改变节次", f"{before} / {after}")

    # --- 设置页
    ns = h.nodes(h.dump())
    gear = [n for n in ns if n["clickable"] and n["x1"] > 950 and n["y1"] < 220]
    if gear:
        h.tap_xy(gear[0]["cx"], gear[0]["cy"]); time.sleep(1.3)
    c.mark("settings", "")
    ns = h.nodes(h.dump())
    t = texts(ns)
    c.mark("settings_list", t[:200])
    for row in ("学期", "个性化", "时间与显示", "提醒", "课程管理", "数据"):
        if row not in t:
            c.problem("P2", f"设置首页缺少「{row}」", "")

    # --- 个性化：开关 + 档位
    tap(ns, "个性化")
    c.mark("personalize", "")
    ns = h.nodes(h.dump()); t = texts(ns)
    c.mark("personalize_content", t[:260])
    # 找所有 switch
    switches = [n for n in ns if n["cls"] == "Switch" or n["checked"] or "开关" in h.label(n)]
    c.mark("switches", f"{len(switches)} 个类 Switch 节点")
    # 点第一个开关，看界面是否变化
    pre = h.shot("qc/shots/adhoc/sw_pre")[1]
    if switches:
        s0 = switches[0]
        h.tap_xy(s0["cx"], s0["cy"]); time.sleep(1.0)
        post = h.shot("qc/shots/adhoc/sw_post")[1]
        c.mark("toggle_switch", f"{pre} -> {post}")
        if pre == post:
            c.problem("P2", "拨动开关界面没有变化（可能点到了文字而非开关）", f"{s0['x1']},{s0['y1']}")
        h.tap_xy(s0["cx"], s0["cy"]); time.sleep(0.8)   # 复原
    else:
        c.problem("P3", "个性化页找不到开关控件", "")

    # --- 时间与显示：折叠行
    h.sh(["shell", "input", "keyevent", "4"]); time.sleep(1.0)
    ns = h.nodes(h.dump())
    tap(ns, "时间与显示")
    c.mark("time_display", "")
    ns = h.nodes(h.dump()); t = texts(ns)
    c.mark("time_content", t[:260])
    # 点第 1 节
    n = h.find(ns, "第 1 节")
    if n:
        h.tap_xy(n["cx"], n["cy"]); time.sleep(1.0)
        c.mark("accordion_open", "")
        ns2 = h.nodes(h.dump())
        t2 = texts(ns2)
        c.mark("accordion_content", t2[:260])
        if "开始" not in t2 and "结束" not in t2:
            c.problem("P2", "点节次行没有展开开始/结束设置", t2[:200])
    else:
        c.problem("P1", "时间与显示页找不到「第 1 节」", t[:200])

    p = c.save(OUT)
    print("saved", p, "problems", len(c.problems))


if __name__ == "__main__":
    main()
