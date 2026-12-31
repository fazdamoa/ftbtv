#!/usr/bin/env python3
"""Windows icon + installer bitmaps for ftbtv, from design/logo/emblem.png (read only; never writes to design/).

Usage: python3 make_icons.py <out_dir>
Writes:
  ftbtv.ico            16, 20, 24, 32, 40, 48, 64, 96, 128, 256 px: the mark on a rounded navy tile (same look as the
                       website favicon, readable on light and dark taskbars)
  wizard.bmp           164x314 MUI2 welcome/finish page bitmap (navy gradient + the mark)
  header.bmp           150x57  MUI2 header bitmap (navy gradient + the mark, right-aligned)
  ftbtv-256.png        preview of the 256 px icon frame
Needs only Pillow (>= 8.1 for ICO append_images). Deterministic output.
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[3]
EMBLEM = ROOT / "design/logo/emblem.png"
NAVY = ((0x1D, 0x21, 0x40), (0x10, 0x12, 0x25))  # same as design/logo/make_emblem.py
ICO_SIZES = (16, 20, 24, 32, 40, 48, 64, 96, 128, 256)


def navy(w: int, h: int) -> Image.Image:
    (r0, g0, b0), (r1, g1, b1) = NAVY
    img = Image.new("RGBA", (w, h))
    d = ImageDraw.Draw(img)
    for y in range(h):
        t = y / max(1, h - 1)
        d.line([(0, y), (w, y)], fill=(round(r0 + (r1 - r0) * t), round(g0 + (g1 - g0) * t), round(b0 + (b1 - b0) * t), 255))
    return img


def mark(em: Image.Image, side: int) -> Image.Image:
    """The emblem cropped to a square around its visible bbox, scaled to side x side."""
    x0, y0, x1, y1 = em.getbbox()
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    half = max(x1 - x0, y1 - y0) / 2
    box = tuple(round(v) for v in (cx - half, cy - half, cx + half, cy + half))
    return em.crop(box).resize((side, side), Image.LANCZOS)


def tile(em: Image.Image, size: int) -> Image.Image:
    # Render big, then downsample once: crisper small sizes than drawing each one directly.
    big = 1024
    t = navy(big, big)
    m = mark(em, round(big * 0.74))
    t.alpha_composite(m, ((big - m.width) // 2, (big - m.height) // 2))
    mask = Image.new("L", (big, big), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, big - 1, big - 1], radius=round(big * 0.2), fill=255)
    t.putalpha(mask)
    return t.resize((size, size), Image.LANCZOS)


def main() -> None:
    out = Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)
    em = Image.open(EMBLEM).convert("RGBA")

    frames = [tile(em, s) for s in ICO_SIZES]
    frames[-1].save(out / "ftbtv.ico", format="ICO", sizes=[(s, s) for s in ICO_SIZES], append_images=frames[:-1])
    frames[-1].save(out / "ftbtv-256.png")

    wiz = navy(164, 314)
    m = mark(em, 112)
    wiz.alpha_composite(m, ((164 - 112) // 2, 70))
    wiz.convert("RGB").save(out / "wizard.bmp")

    hdr = navy(150, 57)
    m = mark(em, 45)
    hdr.alpha_composite(m, (150 - 45 - 8, 6))
    hdr.convert("RGB").save(out / "header.bmp")

    with Image.open(out / "ftbtv.ico") as ico:
        got = sorted(ico.info.get("sizes", ()))
    assert got == sorted((s, s) for s in ICO_SIZES), got
    print(f"icons -> {out} ({', '.join(str(s) for s in ICO_SIZES)} px)")


if __name__ == "__main__":
    main()
