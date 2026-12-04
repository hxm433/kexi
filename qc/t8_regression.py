#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""回归：这轮修的五处（今日可点 / 设置不穿透 / 灰块跳周 / 键盘避让 / 配色）。"""
import sys, time
sys.path.insert(0, "qc")
import harness as h

OUT = "qc/results"


def texts(ns):
    return " | ".join(h.label(n) for n in ns if h.label(n))


def tap(ns, target, nth=1, wait=1.2):
    n = h.find(ns, target, nth)
    if not n:
        return None
    c = h.clickable_for(ns, n)
    h.tap_xy(c["cx"], c["cy"])
    time.sleep(wait)
    return c


def main():
    h.boot()
    c = h.Case("R_regression")
    h.sh(["shell", "am", "force-stop", h.PKG]); time.sleep(0.8)
    h.sh(["shell", "am", "start", "-n", f"{h.PKG}/.MainActivity"]); time.sleep(2.4)

    # --- R1 今日页课程卡 → 详情
    ns = h.nodes(h.dump())
    n = h.find(ns, "离散数学")
    if not n:
        c.problem("P0", "今日页没有课程卡", texts(ns)[:120])
    else:
        h.tap_xy(n["cx"], n["cy"]); time.sleep(1.2)
        t = texts(h.nodes(h.dump()))
        c.mark("today_tap_course", t[:120])
        if "编辑" not in t or "删除" not in t:
            c.problem("P1", "今日页点课程仍然打不开详情", t[:120])
        h.sh(["shell", "input", "keyevent", "4"]); time.sleep(1.0)

    # --- R2 设置页点标题不穿透
    ns = h.nodes(h.dump())
    tap(ns, "周视图")
    h.tap_xy(1007, 143); time.sleep(1.4)
    ns = h.nodes(h.dump())
    before = len(ns)
    c.mark("settings_open", f"nodes={before}")
    h.tap_xy(411, 143)   # 标题区（底层是周次胶囊）
    time.sleep(1.2)
    ns2 = h.nodes(h.dump())
    t2 = texts(ns2)
    c.mark("tap_settings_title", f"nodes={len(ns2)}")
    if "选择周次" in t2 and "个性化" not in t2:
        c.problem("P1", "设置页点标题仍然穿透到周次弹层", t2[:120])
    elif "个性化" not in t2:
        c.problem("P2", "点设置页标题后设置页消失了", t2[:120])

    # --- R3 灰块点击跳周
    h.sh(["shell", "input", "keyevent", "4"]); time.sleep(1.2)   # 关设置
    ns = h.nodes(h.dump())
    # 切到第 5 周（音乐鉴赏在第 5 周的规则里没课，会是灰块）
    tap(ns, "第 3 周")
    time.sleep(0.8)
    ns = h.nodes(h.dump())
    if tap(ns, "5"):
        time.sleep(1.2)
        ns = h.nodes(h.dump())
        c.mark("week5", texts(ns)[:120])
        ghost = h.find(ns, "离散数学")   # 离散数学 1-16 周，都有课，不是灰块
        # 用「音乐鉴赏」：第 2/4/6… 周，第 5 周是灰块
        gh = h.find(ns, "音乐鉴赏")
        if gh:
            h.tap_xy(gh["cx"], gh["cy"]); time.sleep(1.4)
            t = texts(h.nodes(h.dump()))
            c.mark("tap_ghost", t[:140])
            if "第 5 周" in t:
                c.problem("P2", "点灰块没有跳到它真正上的周", t[:120])
        else:
            c.problem("P3", "第 5 周找不到灰块样本", "")

    # --- R4 编辑面板键盘避让
    ns = h.nodes(h.dump())
    tap(ns, "今天")
    ns = h.nodes(h.dump())
    tap(ns, "添加课程")
    ns = h.nodes(h.dump())
    n = h.find(ns, "课程名")
    if n:
        cc = h.clickable_for(ns, n)
        h.tap_xy(cc["cx"], cc["cy"]); time.sleep(1.2)   # 拉起键盘
        c.mark("editor_ime", "")
        ns2 = h.nodes(h.dump())
        save = h.find(ns2, "保存")
        c.mark("editor_ime_nodes", f"save={save and (save['cx'], save['cy'])}")
        # 保存按钮中心必须在键盘上沿之上（键盘约占屏幕底部 40%）
        if save and save["cy"] > 2280 * 0.62:
            c.problem("P1", "键盘弹出后「保存」仍被遮住", str(save and save["cy"]))
        # 尝试直接点保存
        if save:
            h.tap_xy(save["cx"], save["cy"]); time.sleep(1.2)
            t = texts(h.nodes(h.dump()))
            c.mark("save_with_ime", t[:120])
        h.sh(["shell", "input", "keyevent", "4"]); time.sleep(0.8)
        h.sh(["shell", "input", "keyevent", "4"]); time.sleep(0.8)
    else:
        c.problem("P1", "编辑面板找不到课程名输入框", "")

    c.mark("final", "")
    p = c.save(OUT)
    print("saved", p, "problems", len(c.problems))


if __name__ == "__main__":
    main()
