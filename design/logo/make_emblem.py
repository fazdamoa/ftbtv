"""Renders emblem.svg (the glitched chevron) with headless Chromium into emblem.png, then writes the app/web assets
built from it.

    python3 design/logo/make_emblem.py [path/to/chrome]        (needs Pillow + Playwright's Chromium)

Launcher: adaptive icon = navy background layer + the mark as foreground; the monochrome (themed) layer is the mark
without its cyan ghost (#ghost), so the shape stays crisp.
"""

import re
import subprocess
import sys
import tempfile
from glob import glob
from pathlib import Path

from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
NAVY = ((0x1D, 0x21, 0x40), (0x10, 0x12, 0x25))  # icon tile, top → bottom
MARK_FILL = 0.68  # the mark's 512 box as a share of the 108dp launcher layer (the chevron stays in the 66dp circle)
RENDER = 1024


def chrome() -> str:
    if len(sys.argv) > 1:
        return sys.argv[1]
    return sorted(glob(str(Path.home() / ".cache/ms-playwright/chromium-*/chrome-linux64/chrome")))[-1]


def render(svg: str) -> Image.Image:
    """svg (512 viewBox) → RENDER² RGBA on a transparent background."""
    with tempfile.TemporaryDirectory() as tmp:
        page = Path(tmp) / "e.html"
        page.write_text(f"<!doctype html><html><body style='margin:0;background:transparent'>"
                        f"{svg.replace('<svg ', f'<svg width={RENDER} height={RENDER} ', 1)}</body></html>")
        out = Path(tmp) / "e.png"
        subprocess.run([chrome(), "--headless=new", "--no-sandbox", "--disable-gpu", "--hide-scrollbars",
                        "--default-background-color=00000000", f"--window-size={RENDER},{RENDER}",
                        f"--screenshot={out}", page.as_uri()], check=True, capture_output=True)
        return Image.open(out).convert("RGBA").copy()


def navy(size: int) -> Image.Image:
    """Square of the coin's vertical navy gradient."""
    (r0, g0, b0), (r1, g1, b1) = NAVY
    img = Image.new("RGB", (size, size))
    d = ImageDraw.Draw(img)
    for y in range(size):
        t = y / max(1, size - 1)
        d.line([(0, y), (size, y)], fill=(round(r0 + (r1 - r0) * t), round(g0 + (g1 - g0) * t), round(b0 + (b1 - b0) * t)))
    return img


def centred(layer: Image.Image, size: int, fill: float) -> Image.Image:
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    e = layer.resize((round(size * fill),) * 2, Image.LANCZOS)
    out.paste(e, ((size - e.width) // 2, (size - e.height) // 2), e)
    return out


def main() -> None:
    svg = (HERE / "emblem.svg").read_text()
    em = render(svg)
    solid = render(re.sub(r"<path id=\"ghost\"[^>]*/>", "", svg))
    em.save(HERE / "emblem.png", optimize=True)

    # Android launcher (adaptive): navy background, the mark as foreground, monochrome = the mark without its ghost
    res = ROOT / "android/app/src/main/res"
    for dens, px in (("mdpi", 108), ("hdpi", 162), ("xhdpi", 216), ("xxhdpi", 324), ("xxxhdpi", 432)):
        d = res / f"mipmap-{dens}"
        d.mkdir(parents=True, exist_ok=True)
        centred(em, px, MARK_FILL).save(d / "ic_launcher_foreground.png", optimize=True)
        navy(px).save(d / "ic_launcher_background.png", optimize=True)
        mono = Image.new("RGBA", (px, px), (255, 255, 255, 0))
        mono.putalpha(centred(solid, px, MARK_FILL).getchannel("A"))
        mono.save(d / "ic_launcher_monochrome.png", optimize=True)

    # In-app (core/ui): the mark at 192 px for the rail/header/login (scaled down by Compose)
    ui = ROOT / "android/core/ui/src/main/res/drawable-nodpi"
    ui.mkdir(parents=True, exist_ok=True)
    em.resize((192, 192), Image.LANCZOS).save(ui / "ft_emblem.png", optimize=True)

    # Website: the mark in the header; favicon = the mark on a rounded navy tile; iOS wants an opaque square
    web = ROOT / "server/app/static/brand"
    web.mkdir(parents=True, exist_ok=True)
    em.resize((256, 256), Image.LANCZOS).save(web / "emblem.png", optimize=True)
    fav = navy(256).convert("RGBA")
    fav.alpha_composite(centred(em, 256, 1.08))
    rounded = Image.new("L", (256, 256), 0)
    ImageDraw.Draw(rounded).rounded_rectangle([0, 0, 255, 255], radius=56, fill=255)
    fav.putalpha(rounded)
    fav.resize((64, 64), Image.LANCZOS).save(web / "favicon.png", optimize=True)
    touch = navy(180).convert("RGBA")
    touch.alpha_composite(centred(em, 180, 0.9))
    touch.convert("RGB").save(web / "apple-touch-icon.png", optimize=True)
    print("emblem", em.size)


if __name__ == "__main__":
    main()
