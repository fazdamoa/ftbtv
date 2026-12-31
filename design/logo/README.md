# Logo

The mark is a rounded chevron with two strips knocked sideways and a cyan ghost behind it, like a video glitch: coral to
pink on navy. The wordmark is "ftbtv" in Outfit ExtraBold, as outlines. ([Outfit](https://github.com/google/fonts/tree/main/ofl/outfit)
is under the SIL Open Font License.)

| File | What |
|---|---|
| `emblem.svg` | **The source of the mark.** `#ghost` is the cyan copy; the one-colour launcher icon leaves it out. |
| `make_emblem.py` | Renders `emblem.svg` with headless Chromium into `emblem.png`, the Android launcher layers (`mipmap-*`), `ft_emblem.png` in `core/ui`, and the website's `emblem.png`, `favicon.png` and `apple-touch-icon.png`. |
| `make_logo.py` | Turns "ftbtv" into outlines: `wordmark.svg`, the website's `wordmark.svg` (white) and `wordmark-on-light.svg` (dark), and Android's `ft_wordmark.xml`. |
| `render_banners.sh` | The Android TV launcher banner (`tv_banner.png` in `drawable-xhdpi` and `-xxxhdpi`). |

After changing the mark or the name, make everything again from the repository's root:

```bash
pip install pillow fonttools playwright && playwright install chromium    # in a virtual environment
python design/logo/make_emblem.py
python design/logo/make_logo.py "/path/to/Outfit[wght].ttf"
bash design/logo/render_banners.sh
```

If the wordmark's proportions change, `make_logo.py` prints the new ones: put them in `WORDMARK_ASPECT` in
`android/core/ui/…/components/Brand.kt` and in `brand()` in `server/app/install_page.py`. The desktop app has its own
copies in `desktop/core/ui/src/main/resources/ftbtv/brand/`, and the Windows installer makes its icon with
`desktop/packaging/icons/make_icons.py`.

The name itself is in `android/app/src/main/res/values/strings.xml` (`app_name`), `BRAND_NAME` in `Tokens.kt`, and the
server's page titles.
