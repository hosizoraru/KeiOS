#!/usr/bin/env python3
"""结构性规则体检：只查那种"改完不报错、以后才咬人"的约定。

三条规则，都是有前车之鉴的：
  1. MainActivity 不许自己发网络请求 —— 它一联网，界面就得等，主路径就废了一半。
  2. res/layout 里不许出现硬编码颜色 —— 深色/浅色两套主题下必有一边看不清。
  3. 每个 res/layout 都必须被 R.layout 引用 —— 否则它就是一份没人校验的旧设计稿。

用法：python3 tools/rules.py    有违规就非零退出。
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "src", "com", "gupdate", "app")
RES = os.path.join(ROOT, "res")

problems = []


def read(path):
    with open(path, encoding="utf-8") as handle:
        return handle.read()


def check_no_network_in_activity():
    text = read(os.path.join(SRC, "MainActivity.java"))
    for needle in ("openConnection(", "new URL(", "HttpURLConnection"):
        if needle in text:
            problems.append(
                "MainActivity 里出现了 %s —— 网络请求放 UpdateChecker/ForkApi/DiscoverPane"
                % needle)


def check_layout_colors():
    layout_dir = os.path.join(RES, "layout")
    pattern = re.compile(r'(android:[a-zA-Z]+|app:[a-zA-Z]+)="(#[0-9a-fA-F]{3,8})"')
    for name in sorted(os.listdir(layout_dir)):
        if not name.endswith(".xml"):
            continue
        for number, line in enumerate(read(os.path.join(layout_dir, name)).splitlines(), 1):
            found = pattern.search(line)
            if found:
                problems.append("%s:%d 硬编码颜色 %s，改用 ?attr/k* 或 @color"
                                % (name, number, found.group(2)))


def check_layouts_referenced():
    layout_dir = os.path.join(RES, "layout")
    java = "\n".join(read(os.path.join(SRC, name))
                      for name in os.listdir(SRC) if name.endswith(".java"))
    for name in sorted(os.listdir(layout_dir)):
        if not name.endswith(".xml"):
            continue
        key = "R.layout." + name[:-4]
        if key not in java:
            problems.append("%s 没有被任何代码引用（R.layout.%s）" % (name, name[:-4]))


def main():
    check_no_network_in_activity()
    check_layout_colors()
    check_layouts_referenced()
    if problems:
        for line in problems:
            print("  FAIL " + line)
        print("%d 处违规" % len(problems))
        return 1
    print("RULES PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
