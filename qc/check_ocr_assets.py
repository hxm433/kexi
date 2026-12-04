#!/usr/bin/env python
"""校验 APK 里 OCR 运行时必需的资源都在。

## 这个脚本为什么存在

R16 出现过一个只在 release 包复现的缺陷：截图识别「完全无法使用」，
debug 包却一切正常，报错是「图片里没识别出文字」——与真实原因毫无关系。

真实原因是 `installFromAssets()` 用 `assets.openFd(路径).length` 取文件大小，
而 **aapt 默认对 txt 做 deflate，openFd 只能打开 Stored（未压缩）的条目**，
于是 `ppocr_dict.txt` 抛 FileNotFoundException。异常被吞成一句字符串，
日志里只剩「字典没解出来」，模型因此加载失败。

两个 .onnx 在 `noCompress` 列表里是 Stored，所以 openFd 不报错 ——
唯独字典缺失，这个组合让问题非常难定位。

单测跑在 JVM 上碰不到 AssetManager，抓不到这类问题；只能查 APK 本身。

## 判定规则

- 三个资源必须存在且大于阈值（防截断 / 防被 shrinkResources 删）
- **任何压缩（deflate）的 ocr 资源都算 FAIL**：代码里只要出现一次
  `openFd` 就会在 release 包上炸，而 debug 包不复现，回归成本极高。
  统一要求 all-Stored，用 noCompress 保证，比事后排查便宜得多。

用法：
  python qc/check_ocr_assets.py dist/课隙-1.24-审查R16.apk
  python qc/check_ocr_assets.py            # 默认查 release 产物
"""
import sys
import zipfile

REQUIRED = [
    "assets/ocr/ppocr_det.onnx",
    "assets/ocr/ppocr_rec.onnx",
    "assets/ocr/ppocr_dict.txt",
]

MIN_SIZES = {
    "assets/ocr/ppocr_det.onnx": 1_000_000,
    "assets/ocr/ppocr_rec.onnx": 3_000_000,
    "assets/ocr/ppocr_dict.txt": 10_000,
}


def main(argv):
    apk = argv[1] if len(argv) > 1 else "app/build/outputs/apk/release/app-release.apk"
    try:
        zf = zipfile.ZipFile(apk)
    except FileNotFoundError:
        print(f"[SKIP] 找不到 {apk}")
        return 0

    infos = {i.filename: i for i in zf.infolist()}
    failures = []

    for path in REQUIRED:
        info = infos.get(path)
        if info is None:
            failures.append(f"{path} 不在 APK 里（被 shrinkResources 删了？见 res/raw/keep.xml）")
            continue
        if info.file_size < MIN_SIZES[path]:
            failures.append(
                f"{path} 只有 {info.file_size} 字节，小于预期 {MIN_SIZES[path]}（文件被截断？）"
            )
            continue
        if info.compress_type != zipfile.ZIP_STORED:
            failures.append(
                f"{path} 是压缩条目（deflate）—— assets.openFd() 打不开它，"
                f"release 包会静默失败。把它加进 build.gradle.kts 的 noCompress。"
            )
            continue
        print(f"  OK  {path:36s} {info.file_size:>9,}B  Stored")

    if failures:
        print("\nFAIL")
        for f in failures:
            print(f"  ✗ {f}")
        return 1

    print("\nPASS  OCR 资源完整且全部未压缩")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))