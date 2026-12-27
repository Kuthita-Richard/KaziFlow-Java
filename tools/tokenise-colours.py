#!/usr/bin/env python3
"""Replaces typed-in colour values in the screens with named colours defined in main.css (light) and dark.css (dark),
so both themes reach every element. Safe to run again on new code. Documents (services/) are left alone."""
import glob, re

TEXT = {"#102a4c": "-c-text", "#35496a": "-c-text2", "#4a5d7c": "-c-muted", "#5b6f8f": "-c-faint",
        "#1b5fd1": "-c-primary-ink", "#154bab": "-c-primary-ink", "#1e40af": "-c-primary-ink", "#0b7a53": "-c-ok-ink", "#0f766e": "-c-ok-ink",
        "#166534": "-c-ok-ink", "#15803d": "-c-ok-ink", "#c42b3c": "-c-bad-ink", "#991b1b": "-c-bad-ink",
        "#b91c1c": "-c-bad-ink", "#9a5b00": "-c-warn-ink", "#92400e": "-c-warn-ink", "#b45309": "-c-warn-ink", "#6a45cf": "-c-violet-ink",
        "#334155": "-c-text2", "#0369a1": "-c-primary-ink", "#6d28d9": "-c-violet-ink"}
SURFACE = {"#f0f8ff": "-c-page", "#fbfdff": "-c-card", "#ffffff": "-c-card", "#e4f0fc": "-c-hover", "#d3e3f5": "-c-line",
           "#b7cde8": "-c-line2", "#e3f0ff": "-c-primary-soft", "#dbeafe": "-c-primary-soft", "#dcfce7": "-c-ok-soft",
           "#f0fdf4": "-c-ok-soft", "#d1fae5": "-c-ok-soft", "#fee2e2": "-c-bad-soft", "#fef2f2": "-c-bad-soft",
           "#fef3c7": "-c-warn-soft", "#fffbeb": "-c-warn-soft", "#fff7ed": "-c-warn-soft", "#ede9fe": "-c-violet-soft",
           "#f5f3ff": "-c-violet-soft", "#fecaca": "-c-bad-soft", "#fca5a5": "-c-bad-soft",
           "#bfdbfe": "-c-primary-soft", "#e0f2fe": "-c-primary-soft", "#f0f9ff": "-c-primary-soft", "#fde68a": "-c-warn-soft",
           "#fcd34d": "-c-warn-soft", "#fce7f3": "-c-violet-soft"}
HEX = re.compile(r"#[0-9a-fA-F]{6}(?![0-9a-fA-F])")

def declarations(text):
    def one(m):
        prop, value = m.group(1), m.group(2)
        table = TEXT if prop.endswith("text-fill") else SURFACE
        value = HEX.sub(lambda h: table.get(h.group(0).lower(), h.group(0)), value)
        if "background" in prop: value = re.sub(r"\bwhite\b", "-c-card", value)
        return prop + ":" + value
    return re.sub(r"(-fx-[a-z-]*(?:text-fill|background-color|background|border-color|control-inner-background))\s*:([^;\"{}]*)", one, text)

def java(text):
    out = []
    for line in text.split("\n"):
        if "Color." not in line and "Paint." not in line and "fixed:" not in line:      # Java paint code cannot resolve named colours
            line = declarations(line)
            # a colour held in a string on its own, or in the second half of a split declaration
            line = re.sub(r'"(#[0-9a-fA-F]{6})"', lambda m: '"' + {**SURFACE, **TEXT}.get(m.group(1).lower(), m.group(1)) + '"', line)
            line = re.sub(r'"(#d3e3f5|#b7cde8)(?= )', lambda m: '"' + SURFACE[m.group(1)], line)
        out.append(line)
    return "\n".join(out)

if __name__ == "__main__":
    for f in glob.glob("src/main/java/com/kaziflow/**/*.java", recursive=True):
        p = f.replace("\\", "/")
        if "/services/" in p or "/dao/" in p or p.endswith("CustomReportHtml.java"): continue   # documents and saved data
        old = open(f, encoding="utf-8", newline="").read()
        new = java(old)
        if new != old: open(f, "w", encoding="utf-8", newline="").write(new)
    css = "src/main/resources/styles/main.css"
    old = open(css, encoding="utf-8").read()
    # the colour definitions themselves (first block) stay as values
    head, mark, body = old.partition("/* end of colour names */")
    if mark: open(css, "w", encoding="utf-8").write(head + mark + declarations(body))
