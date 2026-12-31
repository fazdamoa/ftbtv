#!/usr/bin/env python3
"""Smoke image only: a fresh wine prefix has no Windows fonts, and Compose/Skia (DirectWrite) looks up families by
name (Segoe UI, Arial, ...). Writes renamed copies of the Liberation fonts under those names into <fonts dir>.
Usage: alias-fonts.py <liberation dir> <out dir>   (needs fontTools: Debian python3-fonttools)"""
import sys
from pathlib import Path

from fontTools.ttLib import TTFont

SRC, OUT = Path(sys.argv[1]), Path(sys.argv[2])
ALIASES = {"LiberationSans": ["Segoe UI", "Arial"], "LiberationSerif": ["Times New Roman"], "LiberationMono": ["Consolas", "Courier New"]}
STYLES = {"Regular": "Regular", "Bold": "Bold", "Italic": "Italic", "BoldItalic": "Bold Italic"}

for base, names in ALIASES.items():
    for suffix, style in STYLES.items():
        src = SRC / f"{base}-{suffix}.ttf"
        if not src.exists():
            continue
        for family in names:
            font = TTFont(src)
            full = family if style == "Regular" else f"{family} {style}"
            ps = (family + "-" + style).replace(" ", "")
            for rec in font["name"].names:
                if rec.nameID in (1, 16):
                    rec.string = family
                elif rec.nameID == 4:
                    rec.string = full
                elif rec.nameID == 6:
                    rec.string = ps
            font.save(OUT / f"{ps}.ttf")
            print("alias", full)

# Register every font in OUT (wine's DirectWrite system collection reads HKLM\...\Fonts, not just the folder).
lines = ["Windows Registry Editor Version 5.00", "", r"[HKEY_LOCAL_MACHINE\Software\Microsoft\Windows NT\CurrentVersion\Fonts]"]
for ttf in sorted(OUT.glob("*.ttf")):
    try:
        full = TTFont(ttf)["name"].getDebugName(4)
    except Exception:
        continue
    lines.append(f'"{full} (TrueType)"="{ttf.name}"')
(OUT.parent / "ftbtv-fonts.reg").write_text("\r\n".join(lines) + "\r\n", encoding="utf-16")
print("registered", len(lines) - 3, "fonts")
