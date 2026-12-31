# syntax=docker/dockerfile:1
# Build environment for the ftbtv apps: JDK 17, the Android SDK packages the project needs, and the tools the Windows
# installer build needs. It contains no source code: the repo is mounted at /src and /src/builder/build.sh does the
# work. See README.md for how to run it.
#
# Building this image accepts the Android SDK License Agreement (https://developer.android.com/studio/terms) on your
# behalf: sdkmanager refuses to install the SDK packages otherwise.
#
# The Windows toolchain (zig, NSIS, 7-Zip, the Java runtime and libmpv that get bundled) and the Gradle caches are not
# in the image. They are downloaded on the first build, checked against pinned hashes, and kept in the cache volume.
FROM eclipse-temurin:17.0.21.1_2-jdk-jammy@sha256:163b4478e9f04b27dfa6e0c598fe27727b7bf79b75acd2638cff9d264c258735

# Google ships aapt2 (part of every Android build) for x86-64 Linux only, and the pinned zig and NSIS are x86-64 too.
RUN arch="$(dpkg --print-architecture)"; \
    if [ "$arch" != amd64 ]; then \
      echo "The ftbtv builder needs an x86-64 (amd64) machine; this one is $arch." >&2; \
      echo "Use the ready-made apps from the project's Releases page (https://github.com/fazdamoa/ftbtv/releases), or build on an x86-64 PC." >&2; \
      exit 1; \
    fi

# openssl: signing Windows updates. python3-pil: icons and installer artwork. rsync: working copy of the source. unzip/xz-utils/curl: toolchain downloads.
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      ca-certificates curl openssl python3 python3-pil rsync unzip xz-utils \
 && rm -rf /var/lib/apt/lists/*

ENV ANDROID_HOME=/opt/android-sdk
# Android command-line tools 12.0, then exactly the packages the build uses (compileSdk 35, AGP 8.9's build tools).
ARG CMDLINE_TOOLS_FILE=commandlinetools-linux-11076708_latest.zip
ARG CMDLINE_TOOLS_SHA256=2d2d50857e4eb553af5a6dc3ad507a17adf43d115264b1afc116f95c92e5e258
RUN set -eu; \
    mkdir -p "$ANDROID_HOME/cmdline-tools" /tmp/sdk; \
    curl -fsSL --retry 3 -o /tmp/sdk/tools.zip "https://dl.google.com/android/repository/$CMDLINE_TOOLS_FILE"; \
    echo "$CMDLINE_TOOLS_SHA256  /tmp/sdk/tools.zip" | sha256sum -c -; \
    unzip -q /tmp/sdk/tools.zip -d /tmp/sdk; \
    mv /tmp/sdk/cmdline-tools "$ANDROID_HOME/cmdline-tools/latest"; \
    rm -rf /tmp/sdk; \
    sdkmanager="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"; \
    yes | "$sdkmanager" --licenses >/dev/null; \
    "$sdkmanager" --install "platforms;android-35" "build-tools;35.0.0" >/dev/null; \
    test -x "$ANDROID_HOME/build-tools/35.0.0/aapt2"; \
    rm -rf /root/.android; \
    chmod -R a+rX "$ANDROID_HOME"

# World-writable so the container can run as any user (docker run --user); a new named volume inherits this mode.
RUN mkdir -p /cache /out /secrets && chmod 1777 /cache /out
VOLUME /cache

WORKDIR /src
ENTRYPOINT ["bash", "/src/builder/build.sh"]
