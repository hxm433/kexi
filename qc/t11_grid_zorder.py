# -*- coding: utf-8 -*-
"""t11：格子可读性 + 拉伸预览图层，两项都用像素量，不靠看代码。

用法（模拟器 1080x2400 / density 2.625，表头 y=424、行高 168、列宽 128）：
    python qc/t11_grid_zorder.py \
        --grid qc/shot_glass.png \
        --base qc/shot_glass.png \
        --drag qc/shot_resize_mid.png \
        --out qc/results/t11_grid_zorder.json

--grid  静态周视图截图（量格线对比度）
--base  拉伸前截图（量卡片顶边原色）
--drag  拉伸进行中的截图（量虚线是否压在卡片上）

判定：
  格线 |ΔL| >= 25 / 255 视为「看得见」（改前实测 0–3）
  卡片顶边在拉伸中出现 >= 20 个主色像素 = 虚线画在卡片之上
"""
import argparse
import json
import os

from PIL import Image

TABLE_TOP = 419      # 表格绘制原点（卡片顶 424 减去 2dp ≈ 5px）
ROW_H = 168          # 64dp @ 2.625
COL_W = 128
TIME_COL = 142       # 54dp ≈ 142px
COLS = 7
PRIMARY = (103, 80, 164)   # LightPrimary 0xFF6750A4
TOL = 60


def lum(p):
    return 0.2126 * p[0] + 0.7152 * p[1] + 0.0722 * p[2]


def near(p, target=PRIMARY, tol=TOL):
    return all(abs(p[i] - target[i]) <= tol for i in range(3))


def h_lines(img, rows=range(1, 11), x=995):
    """每条横线在 ±4px 内取最暗的一行，和它下方 40px 的格内底色比。"""
    out = []
    for r in rows:
        y0 = TABLE_TOP + ROW_H * r
        best = None
        for dy in range(-4, 5):
            v = sum(lum(img.getpixel((xx, y0 + dy))) for xx in (x - 5, x, x + 5)) / 3
            if best is None or v < best[1]:
                best = (y0 + dy, v)
        y, line = best
        inside = sum(lum(img.getpixel((xx, y + 40))) for xx in (x - 5, x, x + 5)) / 3
        out.append({"row": r, "y": y, "line": round(line, 1),
                    "inside": round(inside, 1), "delta": round(abs(line - inside), 1)})
    return out


def v_lines(img, ys=(900, 940, 980)):
    out = []
    for i in range(1, COLS):
        x0 = 163 + COL_W * i
        best = None
        for dx in range(-3, 4):
            v = sum(lum(img.getpixel((x0 + dx, yy))) for yy in ys) / len(ys)
            if best is None or v < best[1]:
                best = (x0 + dx, v)
        x, line = best
        inside = sum(lum(img.getpixel((x + 40, yy))) for yy in ys) / len(ys)
        out.append({"col": i, "x": x, "line": round(line, 1),
                    "inside": round(inside, 1), "delta": round(abs(line - inside), 1)})
    return out


def purple_row(img, y, x1=170, x2=286):
    return sum(1 for x in range(x1, x2) if near(img.getpixel((x, y))))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--grid", required=True)
    ap.add_argument("--base", required=True)
    ap.add_argument("--drag", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()

    grid = Image.open(a.grid).convert("RGB")
    base = Image.open(a.base).convert("RGB")
    drag = Image.open(a.drag).convert("RGB")

    # 卡片顶边：高等数学(上) 周一第 1-2 节，uiautomator 边界 [168,424][286,750]
    top_band = list(range(421, 431))
    bottom_band = list(range(911, 921))
    grid_top = [{"y": y, "base": purple_row(base, y), "drag": purple_row(drag, y)} for y in top_band]
    grid_bottom = [{"y": y, "base": purple_row(base, y), "drag": purple_row(drag, y)} for y in bottom_band]

    def tint(img, xy):
        p = img.getpixel(xy)
        return {"rgb": list(p), "L": round(lum(p), 1)}

    res = {
        "horizontal": h_lines(grid),
        "vertical": v_lines(grid),
        "zorder": {
            "top_edge": grid_top,
            "bottom_edge": grid_bottom,
            "card_interior": {"base": tint(base, (220, 470)), "drag": tint(drag, (220, 470))},
            "empty_cell": {"base": tint(base, (220, 850)), "drag": tint(drag, (220, 850))},
        },
    }

    h = [r["delta"] for r in res["horizontal"]]
    v = [r["delta"] for r in res["vertical"]]
    top_max = max(r["drag"] for r in grid_top)
    bottom_max = max(r["drag"] for r in grid_bottom)
    res["verdict"] = {
        "horizontal_min": min(h),
        "vertical_min": min(v),
        "grid_ok": min(h) >= 25 and min(v) >= 25,
        "top_edge_purple_max": top_max,
        "bottom_edge_purple_max": bottom_max,
        "zorder_ok": top_max >= 20 and bottom_max >= 20,
        # 填充压过卡片：卡片内部在拉伸中变暗
        "fill_over_card": res["zorder"]["card_interior"]["drag"]["L"]
                          < res["zorder"]["card_interior"]["base"]["L"],
    }

    os.makedirs(os.path.dirname(a.out), exist_ok=True)
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump(res, f, ensure_ascii=False, indent=2)

    print(json.dumps(res["verdict"], ensure_ascii=False, indent=2))
    print("horizontal deltas:", h)
    print("vertical deltas:  ", v)
    return 0 if res["verdict"]["grid_ok"] and res["verdict"]["zorder_ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
