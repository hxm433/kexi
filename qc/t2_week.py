#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用例 B：周视图交互 —— 点击详情 / 长按拖动 / 边缘缩放 / 空槽 / 时间栏 / 周条滑动。"""
import re, sys, time
sys.path.insert(0, "qc")
import harness as h

OUT = "qc/results"


def tap(ns, target, nth=1, wait=1.0):
    n = h.find(ns, target, nth)
    if not n:
        return None, f"NOT FOUND {target}"
    c = h.clickable_for(ns, n)
    h.tap_xy(c["cx"], c["cy"])
    time.sleep(wait)
    return c, f"({c['cx']},{c['cy']})"


def drag(x1, y1, x2, y2, hold=0.9, steps=6, step_wait=0.12):
    """长按后拖动：input swipe 走不了，必须手搓 motionevent。"""
    h.sh(["shell", "input", "motionevent", "DOWN", str(x1), str(y1)])
    time.sleep(hold)
    for i in range(1, steps + 1):
        x = int(x1 + (x2 - x1) * i / steps)
        y = int(y1 + (y2 - y1) * i / steps)
        h.sh(["shell", "input", "motionevent", "MOVE", str(x), str(y)])
        time.sleep(step_wait)
    h.sh(["shell", "input", "motionevent", "UP", str(x2), str(y2)])
    time.sleep(1.4)


def dump_courses(tag=""):
    h.sh(["shell", "logcat", "-c"])
    h.sh(["shell", "am", "broadcast", "-a", "com.kexi.timetable.DEBUG_IMPORT",
          "-n", f"{h.PKG}/.debug.DebugImportReceiver", "--es", "action", "dump"])
    time.sleep(2.5)
    out = h.sh(["logcat", "-d", "-s", "KEXI_IMPORT"])
    lines = [l.split("KEXI_IMPORT: ", 1)[-1] for l in out.splitlines() if "·" in l or "DUMP" in l]
    print(f"  -- dump {tag}: {len(lines)} 行")
    for l in lines:
        print("     ", l)
    return lines


def ensure_app():
    h.sh(["shell", "am", "start", "-n", f"{h.PKG}/.MainActivity"])
    time.sleep(1.8)


def main():
    h.boot()
    c = h.Case("B_week")
    ensure_app()
    ns = h.nodes(h.dump())
    # 确保在周视图
    if h.find(ns, "课程表") is None:
        tap(ns, "周视图")
        ns = h.nodes(h.dump())
    c.mark("week_view", "进入周视图")

    # --- B1 点课程块 → 详情
    n = h.find(ns, "离散数学")
    if not n:
        c.problem("P0", "周视图里找不到「离散数学」块", "")
    else:
        h.tap_xy(n["cx"], n["cy"])
        time.sleep(1.1)
        c.mark("tap_block", f"({n['cx']},{n['cy']})")
        ns2 = h.nodes(h.dump())
        t2 = " | ".join(h.label(x) for x in ns2)
        c.mark("detail", t2[:200])
        has_detail = any(k in t2 for k in ("编辑", "删除", "上课周次"))
        if not has_detail:
            c.problem("P1", "点课程块没有打开详情", t2[:160])
        else:
            c.mark("detail_ok", "")
        h.sh(["shell", "input", "keyevent", "4"])
        time.sleep(1.0)
        c.mark("close_detail", "")

    # --- B2 长按拖动（竖向 +2 节）
    ns = h.nodes(h.dump())
    n = h.find(ns, "音乐鉴赏") or h.find(ns, "计算机网络")
    if n:
        before = dump_courses("before drag")
        drag(n["cx"], n["cy"], n["cx"], n["cy"] + 200)
        c.mark("drag_vertical", f"from ({n['cx']},{n['cy']}) +200px")
        after = dump_courses("after drag")
        c.mark("drag_result", f"{len(before)} -> {len(after)}")
        if before == after:
            c.problem("P2", "长按拖动后数据没变化", "可能手势被外层滚动吞掉或落点解析失败")
    else:
        c.problem("P1", "找不到可拖动的课程块", "")

    # --- B3 边缘缩放
    ns = h.nodes(h.dump())
    n = h.find(ns, "数据库")
    if not n:
        n = h.find(ns, "软件工程")
    if n:
        before = dump_courses("before resize")
        # 底边往下拖一节
        drag(n["cx"], n["y2"] - 6, n["cx"], n["y2"] + 60, hold=0.8, steps=4)
        c.mark("resize", f"from ({n['cx']},{n['y2'] - 6})")
        after = dump_courses("after resize")
        if before == after:
            c.problem("P3", "拖底边没有改变结束节次", "")

    # --- B4 点空白格
    ns = h.nodes(h.dump())
    hit = [x for x in ns if x["clickable"]]
    c.mark("blank_tap_pre", f"clickable={len(hit)}")
    h.tap_xy(880, 1400)   # 周五靠下的空白
    time.sleep(1.0)
    c.mark("blank_tap", "点周五空白格")
    ns2 = h.nodes(h.dump())
    t2 = " | ".join(h.label(x) for x in ns2)
    if len(ns2) == len(ns):
        c.problem("P3", "点空白格没有任何反应（也无加课入口）", "")

    # --- B5 点左侧时间栏 → 时间设置
    ns = h.nodes(h.dump())
    ok, info = tap(ns, "08:00", wait=1.3)
    c.mark("tap_timecol", info)
    ns2 = h.nodes(h.dump())
    t2 = " | ".join(h.label(x) for x in ns2)
    c.mark("after_timecol", t2[:160])
    if "设置" not in t2 and "时间" not in t2:
        c.problem("P2", "点左侧时间栏没有进入时间设置", t2[:160])
    h.sh(["shell", "input", "keyevent", "4"])
    time.sleep(1.0)

    # --- B6 周条滑动
    ns = h.nodes(h.dump())
    tap(ns, "第 3 周", wait=0.9)
    c.mark("capsule", "")
    h.sh(["shell", "input", "keyevent", "4"])
    time.sleep(0.6)
    ns = h.nodes(h.dump())
    h.swipe(900, 190, 200, 190, 400)   # 周条向左滑
    time.sleep(1.0)
    c.mark("weekstrip_swipe", "周条左滑")
    ns2 = h.nodes(h.dump())
    t2 = " | ".join(h.label(x) for x in ns2)
    c.mark("weekstrip_after", t2[:120])

    p = c.save(OUT)
    print("saved", p, "problems", len(c.problems))


if __name__ == "__main__":
    main()
