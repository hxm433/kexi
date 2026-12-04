#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""验证长按拖动：拖动过程中截图，看课程块是否抬起/出现预览；结束后看数据。"""
import sys, time
sys.path.insert(0, "qc")
import harness as h

h.boot()
h.sh(["shell", "am", "force-stop", h.PKG]); time.sleep(0.5)
h.sh(["shell", "am", "start", "-n", f"{h.PKG}/.MainActivity"]); time.sleep(2)
ns = h.nodes(h.dump())
n = h.find(ns, "周视图")
if n:
    c = h.clickable_for(ns, n); h.tap_xy(c["cx"], c["cy"]); time.sleep(1.2)

ns = h.nodes(h.dump())
target = h.find(ns, "音乐鉴赏")
print("target", target and (target["cx"], target["cy"], target["y1"], target["y2"]))
x, y = target["cx"], target["cy"]
cell = (target["y2"] - target["y1"]) / 2.0   # 2 节高，估一节像素

# 按下 → 等长按 → 分多步移动 → 每步截图
h.sh(["shell", "input", "motionevent", "DOWN", str(x), str(y)])
time.sleep(1.0)
print("after DOWN", h.shot("qc/shots/adhoc/drag_1_down")[1])
for i in range(1, 9):
    h.sh(["shell", "input", "motionevent", "MOVE", str(x), str(int(y + cell * 2 * i / 8))])
    time.sleep(0.15)
    if i in (4, 8):
        print(f"after MOVE {i}", h.shot(f"qc/shots/adhoc/drag_2_move{i}")[1])
time.sleep(0.2)
h.sh(["shell", "input", "motionevent", "UP", str(x), str(int(y + cell * 2))])
time.sleep(0.5)
print("after UP", h.shot("qc/shots/adhoc/drag_3_up")[1])
time.sleep(1.5)
print("settled", h.shot("qc/shots/adhoc/drag_4_settle")[1])

h.sh(["shell", "logcat", "-c"])
h.sh(["shell", "am", "broadcast", "-a", "com.kexi.timetable.DEBUG_IMPORT",
      "-n", f"{h.PKG}/.debug.DebugImportReceiver", "--es", "action", "dump"])
time.sleep(2.5)
print(h.sh(["logcat", "-d", "-s", "KEXI_IMPORT"])[-900:])
