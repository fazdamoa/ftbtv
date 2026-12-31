# Wine + Xvfb image for smoke-testing the ftbtv Windows installer on Linux (see smoke-test.sh).
#   docker build -t ftbtv-wine-smoke desktop/packaging/smoke
# Debian trixie = wine 10 (bookworm's wine 8 crashes in java.net.NetworkInterface). A fresh prefix has no Windows
# fonts, which Compose/Skia needs: Liberation/DejaVu go into C:\windows\Fonts, plus copies renamed
# to Segoe UI/Arial/Times New Roman/Consolas (alias-fonts.py).
# ~2 GB; smoke-test.sh removes it afterwards unless --keep-image.
FROM debian:trixie-slim
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      wine wine64 xvfb xauth x11-utils libxcursor1 imagemagick procps ca-certificates fonts-dejavu-core fonts-liberation python3-fonttools \
 && rm -rf /var/lib/apt/lists/*
RUN useradd -m -u 1000 tester
USER tester
ENV PATH=/usr/lib/wine:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin WINEPREFIX=/home/tester/.wine WINEARCH=win64 WINEDEBUG=-all WINEDLLOVERRIDES="mscoree,mshtml=" DISPLAY=:99
# Create the prefix at build time so each run starts fast.
RUN (Xvfb :99 -screen 0 1280x800x24 -ac -nolisten tcp >/dev/null 2>&1 &) \
 && for i in $(seq 1 50); do xdpyinfo >/dev/null 2>&1 && break; sleep 0.2; done \
 && wine wineboot -i && wineserver -w \
 && find /usr/share/fonts/truetype -name '*.ttf' -exec cp {} "$WINEPREFIX/drive_c/windows/Fonts/" \; \
 && wineserver -w && rm -f /tmp/.X99-lock /tmp/.X11-unix/X99
COPY --chown=tester alias-fonts.py /home/tester/alias-fonts.py
RUN python3 /home/tester/alias-fonts.py "$(dirname "$(find /usr/share/fonts -name LiberationSans-Regular.ttf | head -n1)")" \
      "$WINEPREFIX/drive_c/windows/Fonts" \
 && wine regedit /S 'C:\windows\ftbtv-fonts.reg' && wineserver -w
COPY --chown=tester inside.sh /home/tester/inside.sh
ENTRYPOINT ["bash", "/home/tester/inside.sh"]
