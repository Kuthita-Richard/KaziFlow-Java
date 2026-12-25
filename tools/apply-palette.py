#!/usr/bin/env python3
"""The app's colours, in one table. Colours are written inline in many screens, so this rewrites them in the views and
stylesheets; to change the look, edit the table (old value = what is in the files now) and run it once.
Documents that get printed or exported (services/) are deliberately left alone."""
import glob, re, sys

PAGE, CARD = "#f0f8ff", "#fbfdff"          # alice blue page; surfaces one step lighter, not pure white
MAP = {
    "#f8fafc": PAGE,      "#f1f5f9": "#e4f0fc",  "#e2e8f0": "#d3e3f5",  "#cbd5e1": "#b7cde8",
    "#1e293b": "#102a4c", "#475569": "#35496a",  "#64748b": "#4a5d7c",  "#94a3b8": "#5b6f8f",
    "#2563eb": "#1b5fd1", "#1d4ed8": "#154bab",  "#eff6ff": "#e3f0ff",
    "#16a34a": "#0b7a53", "#dc2626": "#c42b3c",  "#d97706": "#9a5b00",  "#7c3aed": "#6a45cf",
    "#0d1b2a": "#0f2744", "#1e2d3d": "#17365c",  "#243447": "#1f4270",
}

def recolour(text):
    text = re.sub(r"#[0-9a-fA-F]{6}(?![0-9a-fA-F]{3,})", lambda m: MAP.get(m.group(0).lower(), m.group(0).lower()) if m.group(0).lower() in MAP else m.group(0), text)
    return re.sub(r"(-fx-(?:control-inner-)?background(?:-color)?:\s*)white\b", lambda m: m.group(1) + CARD, text)

if __name__ == "__main__":
    n = 0
    for pattern in ("src/main/java/com/kaziflow/views/**/*.java", "src/main/java/com/kaziflow/utils/*.java",
                    "src/main/resources/styles/main.css"):
        for f in glob.glob(pattern, recursive=True):
            old = open(f, encoding="utf-8", newline="").read()
            new = recolour(old)
            if new != old:
                open(f, "w", encoding="utf-8", newline="").write(new); n += 1
    print(n, "files recoloured")
