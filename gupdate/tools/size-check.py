#!/usr/bin/env python3
"""单文件行数体检：超过上限只拦"新增"的，老账记在 size-baseline.txt。

为什么要有基线：一上来就不许任何文件超 1000 行，现有大文件会直接把检查变成噪声，
所有人都会关掉它。所以规矩是"这次不许再多一个" —— 基线只减不增，拆小一个就从
基线里删一行，下一个人看到的就是更难超限的仓库。

用法（在工程根）：
    python3 tools/size-check.py            # 有新增就非零退出
    python3 tools/size-check.py --list     # 只打印现状
"""

import os
import sys

LIMIT = 3500
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "src", "com", "gupdate", "app")
BASELINE = os.path.join(ROOT, "tools", "size-baseline.txt")


def lines_of(path):
    with open(path, "rb") as handle:
        return sum(1 for _ in handle)


def main():
    listed = "--list" in sys.argv
    known = set()
    if os.path.exists(BASELINE):
        with open(BASELINE, encoding="utf-8") as handle:
            for line in handle:
                name = line.strip()
                if name and not name.startswith("#"):
                    known.add(name)

    oversized = []
    for name in sorted(os.listdir(SRC)):
        if not name.endswith(".java"):
            continue
        count = lines_of(os.path.join(SRC, name))
        if count > LIMIT:
            oversized.append((name, count))

    for name, count in oversized:
        mark = "基线" if name in known else "新增"
        print(f"[{mark}] {name}: {count} 行（上限 {LIMIT}）")

    fresh = [item for item in oversized if item[0] not in known]
    stale = known - {name for name, _ in oversized}
    if stale and not listed:
        print("基线里这些已经降到上限内了：" + "、".join(sorted(stale))
              + " —— 从 tools/size-baseline.txt 删掉")

    if listed:
        return 0
    if fresh:
        print(f"\n有 {len(fresh)} 个文件越过了新红线：拆小，或者说明为什么它必须这么大。")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
