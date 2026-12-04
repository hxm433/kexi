#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用例 A：今日页全交互。"""
import sys, time
sys.path.insert(0, "qc")
import harness as h

DEV_W, DEV_H = 1080, 2280
OUT = "qc/results"


def tap(ns, target, nth=1, wait=0.9):
    n = h.find(ns, target, nth)
    if not n:
        return False, f"NOT FOUND {target}"
    c = h.clickable_for(ns, n)
    h.tap_xy(c["cx"], c["cy"])
    time.sleep(wait)
    return True, f"({c['cx']},{c['cy']})"


def back(wait=0.9):
    h.sh(["shell", "input", "keyevent", "4"])
    time.sleep(wait)


def main():
    h.boot()
    c = h.Case("A_today")
    h.sh(["shell", "am", "force-stop", h.PKG])
    time.sleep(0.6)
    h.sh(["shell", "am", "start", "-n", f"{h.PKG}/.MainActivity"])
    time.sleep(2.5)
    c.mark("launch", "冷启动后首屏")
    ns = h.nodes(h.dump())

    # A2 导入面板
    ok, info = tap(ns, "导入课表")
    c.mark("tap_import", f"{info}")
    ns2 = h.nodes(h.dump())
    if not ok:
        c.problem("P1", "「导入课表」点不到", info)
    elif not any("截图" in h.label(n) or "文件" in h.label(n) or "教务" in h.label(n) for n in ns2):
        c.problem("P1", "点「导入课表」没有面板出现", f"nodes={len(ns2)}")
    back()
    c.mark("close_import", "返回后")
    ns = h.nodes(h.dump())

    # A3 周次胶囊
    ok, info = tap(ns, "第 3 周")
    c.mark("tap_capsule", info)
    ns2 = h.nodes(h.dump())
    week_hits = [h.label(n) for n in ns2 if "周" in h.label(n)]
    c.mark("week_popup", f"周次节点 {len(week_hits)} 个: {week_hits[:12]}")
    if not ok:
        c.problem("P1", "周次胶囊点不到", info)
    if len(ns2) <= len(ns):
        c.problem("P2", "点周次胶囊没有弹层（节点数没变）", f"{len(ns)} -> {len(ns2)}")
    back()
    c.mark("close_week", "")

    # A4 课程详情
    ns = h.nodes(h.dump())
    ok, info = tap(ns, "离散数学")
    c.mark("tap_course", info)
    ns2 = h.nodes(h.dump())
    texts2 = " | ".join(h.label(n) for n in ns2)
    c.mark("course_detail", texts2[:120])
    if "编辑" not in texts2 and "删除" not in texts2:
        c.problem("P1", "点课程卡没有详情面板", texts2[:120])
    back()
    c.mark("close_detail", "")

    # A5 加日程
    ns = h.nodes(h.dump())
    ok, info = tap(ns, "+ 日程")
    c.mark("tap_add_event", info)
    ns2 = h.nodes(h.dump())
    texts2 = " | ".join(h.label(n) for n in ns2)
    if not any(k in texts2 for k in ("保存", "确定", "标题")):
        c.problem("P1", "点「+ 日程」没有输入框", texts2[:120])
    c.mark("event_sheet", texts2[:120])
    back()
    c.mark("close_event", "")

    # A6 添加课程
    ns = h.nodes(h.dump())
    ok, info = tap(ns, "添加课程")
    c.mark("tap_add_course", info)
    ns2 = h.nodes(h.dump())
    texts2 = " | ".join(h.label(n) for n in ns2)
    c.mark("editor", texts2[:160])
    if "保存" not in texts2:
        c.problem("P1", "点「添加课程」没有编辑面板", texts2[:160])
    back()
    c.mark("close_editor", "")

    # A7 切周视图
    ns = h.nodes(h.dump())
    ok, info = tap(ns, "周视图")
    c.mark("tab_week", info)
    ns2 = h.nodes(h.dump())
    texts2 = " | ".join(h.label(n) for n in ns2)
    c.mark("week_view", texts2[:160])
    if "课程表" not in texts2:
        c.problem("P1", "切不到周视图", texts2[:160])

    # A8 回今日
    ns = h.nodes(h.dump())
    tap(ns, "今天")
    c.mark("tab_today", "")

    p = c.save(OUT)
    print("saved", p, "problems", len(c.problems))


if __name__ == "__main__":
    main()
