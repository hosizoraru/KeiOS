#!/usr/bin/env python3
"""浅色与深色两套主题的可读性体检。

WCAG 对比度按 sRGB 相对亮度算，4.5 是正文门槛、3.0 是大字与图标的门槛。颜色直接读
res/values/styles.xml，不复制一份到脚本里——改主题时这里自动跟着变。

用法（在 gupdate/ 下）：python3 tools/contrast.py [--strict]
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
STYLES = os.path.join(ROOT, "res", "values", "styles.xml")
COLORS = os.path.join(ROOT, "res", "values", "colors.xml")

# 前景 -> 允许的最低对比度。正文 4.5；次要/极淡文字与图标按 3.0 看。
PAIRS = [
    ("kTextPrimary", 4.5),
    ("kTextSecondary", 3.0),
    ("kTextFaint", 3.0),
    ("kAccent", 3.0),
    ("kGood", 3.0),
    ("kDanger", 3.0),
    ("kIconTint", 3.0),
]
BACKGROUNDS = ["kSurface", "kCard", "kSoft"]


def hex_of(text, name):
    match = re.search(r'<item name="' + name + r'">([^<]+)</item>', text)
    return match.group(1).strip() if match else None


def parse_colors():
    out = {}
    if os.path.exists(COLORS):
        text = open(COLORS, encoding="utf-8").read()
        for name, value in re.findall(r'<color name="([^"]+)">([^<]+)</color>', text):
            out[name] = value.strip()
    return out


def resolve(value, palette, depth=0):
    if value is None or depth > 4:
        return None
    value = value.strip()
    if value.startswith("@color/"):
        return resolve(palette.get(value.split("/", 1)[1]), palette, depth + 1)
    if re.fullmatch(r"#[0-9A-Fa-f]{6,8}", value):
        return value
    return None


def rgb(value):
    body = value.lstrip("#")
    if len(body) == 8:
        body = body[2:]  # 丢弃 alpha：对比度算的是不透明底色上的观感
    return tuple(int(body[i:i + 2], 16) / 255.0 for i in (0, 2, 4))


def luminance(value):
    parts = []
    for channel in rgb(value):
        parts.append(channel / 12.92 if channel <= 0.03928
                     else ((channel + 0.055) / 1.055) ** 2.4)
    return 0.2126 * parts[0] + 0.7152 * parts[1] + 0.0722 * parts[2]


def ratio(one, other):
    light, dark = sorted((luminance(one), luminance(other)), reverse=True)
    return (light + 0.05) / (dark + 0.05)


def main():
    palette = parse_colors()
    text = open(STYLES, encoding="utf-8").read()
    styles = re.findall(r'<style name="([^"]+)"[^>]*>(.*?)</style>', text, re.S)
    problems = 0
    for name, body in styles:
        if "kTextPrimary" not in body:
            continue
        print("== " + name)
        for back in BACKGROUNDS:
            base = resolve(hex_of(body, back), palette)
            if not base:
                continue
            for fore, floor in PAIRS:
                front = resolve(hex_of(body, fore), palette)
                if not front:
                    continue
                value = ratio(front, base)
                mark = "OK " if value >= floor else "低 "
                if value < floor:
                    problems += 1
                print("   %s %s / %s = %.2f（门槛 %.1f）" % (mark, fore, back, value, floor))
    print()
    print("低于门槛 %d 处" % problems)
    return 1 if (problems and "--strict" in sys.argv) else 0


if __name__ == "__main__":
    sys.exit(main())