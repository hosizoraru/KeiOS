#!/usr/bin/env python3
"""死代码体检：方法、import、资源、minSdk 分支。

只报告，不拦 CI（加 --strict 才返回非零）。误报留给人判断：反射、XML 里的 id、
平台回调都不在这里的视野里，所以发现数量是"值得看一眼"，不是"必须删"。

用法（在 gupdate/ 下）：python3 tools/scan.py [--strict]
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "src", "com", "gupdate", "app")
MIN_SDK = 26

MODIFIERS = r"(?:public|private|protected|static|final|synchronized|abstract|native|strictfp)"
METHOD = re.compile(
    r"^\s*(?:" + MODIFIERS + r"\s+)+([\w.<>\[\],\s]+?)\s+(\w+)\s*\("
)
SKIP_RETURN = {"if", "for", "while", "switch", "catch", "return", "new", "else", "synchronized"}


def java_files():
    for base, _, names in os.walk(SRC):
        for name in sorted(names):
            if name.endswith(".java"):
                yield os.path.join(base, name)


def read(path):
    with open(path, encoding="utf-8") as handle:
        return handle.read()


def main():
    files = list(java_files())
    texts = {path: read(path) for path in files}
    # 资源可能在布局、主题、清单里被引用，全算进来才不至于把活的说成死的
    joined = "\n".join(texts.values()) + "\n" + all_xml()
    findings = []

    # ---- 未被任何地方引用的方法 ---------------------------------------------
    for path, text in texts.items():
        name = os.path.basename(path)[:-5]
        lines = text.splitlines()
        for index, line in enumerate(lines):
            match = METHOD.match(line)
            if not match:
                continue
            if index > 0 and "@Override" in lines[index - 1]:
                continue
            returns, method = match.group(1).strip(), match.group(2)
            if method in SKIP_RETURN or method == name or returns in SKIP_RETURN:
                continue
            if method.startswith("on") or method in {"run", "call", "compare", "equals", "hashCode",
                                                     "toString", "close", "getView", "getCount",
                                                     "getItem", "getItemId", "values", "valueOf"}:
                continue
            if len(re.findall(r"\b" + re.escape(method) + r"\b", joined)) <= 1:
                findings.append(("方法", name + ".java", method))

    # ---- 未被引用的 import ---------------------------------------------------
    for path, text in texts.items():
        name = os.path.basename(path)
        body = "\n".join(l for l in text.splitlines() if not l.startswith("import "))
        for line in text.splitlines():
            if not line.startswith("import ") or line.startswith("import static"):
                continue
            simple = line.rstrip(";").split(".")[-1].strip()
            if simple and not re.search(r"\b" + re.escape(simple) + r"\b", body):
                findings.append(("import", name, simple))

    # ---- 未被引用的 string / color ------------------------------------------
    res = os.path.join(ROOT, "res")
    for kind, folder, tag, prefix in (("string", "values", "string", "R.string."),
                                      ("color", "values", "color", "R.color.")):
        for path in walk_res(res, folder):
            text = read(path)
            for name in re.findall(r'<' + tag + r' name="([^"]+)"', text):
                if (prefix + name) in joined or ("@%s/%s" % (kind, name)) in joined:
                    continue
                findings.append((kind, os.path.basename(path), name))

    # ---- minSdk 26 之下永远不会走到的分支 -----------------------------------
    for path, text in texts.items():
        for match in re.finditer(r"SDK_INT\s*(<=|<|>=|>)\s*(\d+)", text):
            op, value = match.group(1), int(match.group(2))
            dead = (op in ("<", "<=") and value <= MIN_SDK) or (op in (">", ">=") and value < MIN_SDK)
            if dead:
                line = text[:match.start()].count("\n") + 1
                findings.append(("分支", os.path.basename(path) + ":" + str(line),
                                 "SDK_INT %s %d" % (op, value)))

    for kind, where, what in findings:
        print("[%s] %s — %s" % (kind, where, what))
    print()
    print("共 %d 处待看（minSdk=%d，只报告不拦构建）" % (len(findings), MIN_SDK))
    return 1 if (findings and "--strict" in sys.argv) else 0


def all_xml():
    parts = []
    for root in (os.path.join(ROOT, "res"), ROOT):
        if not os.path.isdir(root):
            continue
        for base, _, names in os.walk(root):
            for name in names:
                if name.endswith(".xml"):
                    parts.append(read(os.path.join(base, name)))
    return "\n".join(parts)


def walk_res(res, folder):
    base = os.path.join(res, folder)
    if not os.path.isdir(base):
        return []
    return [os.path.join(base, n) for n in sorted(os.listdir(base)) if n.endswith(".xml")]


if __name__ == "__main__":
    sys.exit(main())