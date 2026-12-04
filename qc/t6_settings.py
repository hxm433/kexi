#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用例 C2：设置页控件（固定坐标进入，逐步截图 + 语义检查）。"""
import sys, time
sys.path.insert(0, "qc")
import harness as h

OUT = "qc/results"
GEAR = (1007, 143)


def texts(ns):
    return " | ".join(h.label(n) for n in ns if h.label(n))


def tap(ns, target, nth=1, wait=1.1):
    n = h.find(ns, target, nth)
    if not n:
        return False
    c = h.clickable_for(ns, n)
    h.tap_xy(c["cx"], c["cy"])
    time.sleep(wait)
    return True


def main():
    h.boot()
    c = h.Case("C2_settings")
    h.sh(["shell", "am", "force-stop", h.PKG]); time.sleep(0.8)
    h.sh(["shell", "am", "start", "-n", f"{h.PKG}/.MainActivity"]); time.sleep(2.4)
    ns = h.nodes(h.dump())
    tap(ns, "周视图")
    h.tap_xy(*GEAR); time.sleep(1.4)
    c.mark("settings", "")
    ns = h.nodes(h.dump()); t = texts(ns)
    c.mark("settings_list", t[:220])
    for row in ("学期", "个性化", "时间与显示", "提醒", "课程管理", "数据"):
        if row not in t:
            c.problem("P2", f"设置首页缺少「{row}」", "")

    # 个性化
    tap(ns, "个性化")
    c.mark("personalize", "")
    ns = h.nodes(h.dump()); t = texts(ns)
    c.mark("personalize_content", t[:300])
    sw = [n for n in ns if n["cls"] in ("Switch", "SwitchCompat") or "开关" in h.label(n)]
    c.mark("switches", f"{[(h.label(n), n['checked']) for n in sw][:8]}")

    # 用文字找「玻璃」开关行，点它
    for key in ("液态玻璃", "玻璃", "壁纸模糊", "模糊"):
        n = h.find(ns, key)
        if n:
            pre = h.shot("qc/shots/adhoc/g_pre")[1]
            cc = h.clickable_for(ns, n)
            h.tap_xy(cc["cx"], cc["cy"]); time.sleep(1.2)
            post = h.shot("qc/shots/adhoc/g_post")[1]
            c.mark("toggle_glass", f"{key}: {pre}->{post}")
            if pre == post:
                c.problem("P2", f"点「{key}」没有任何视觉变化", f"({cc['cx']},{cc['cy']})")
            break

    # 返回设置首页 → 时间与显示
    h.sh(["shell", "input", "keyevent", "4"]); time.sleep(1.1)
    ns = h.nodes(h.dump())
    if not tap(ns, "时间与显示"):
        c.problem("P1", "返回后找不到「时间与显示」", texts(ns)[:160])
    c.mark("time_display", "")
    ns = h.nodes(h.dump()); t = texts(ns)
    c.mark("time_content", t[:300])
    # 点第 1 节所在行
    n = h.find(ns, "第 1 节") or h.find(ns, "08:00")
    if n:
        cc = h.clickable_for(ns, n)
        h.tap_xy(cc["cx"], cc["cy"]); time.sleep(1.1)
        c.mark("accordion_open", f"({cc['cx']},{cc['cy']})")
        ns2 = h.nodes(h.dump()); t2 = texts(ns2)
        c.mark("accordion_content", t2[:300])
        if "开始" not in t2 and "结束" not in t2:
            c.problem("P2", "点节次行没有展开开始/结束设置", t2[:220])
    else:
        c.problem("P1", "时间与显示页找不到节次行", t[:220])

    p = c.save(OUT)
    print("saved", p, "problems", len(c.problems))


if __name__ == "__main__":
    main()
