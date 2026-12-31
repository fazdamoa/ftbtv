#!/usr/bin/env bash
# Builds a stand-in for the output of `:app:stageWindows` (see "Staging contract" in desktop/README.md) into <out_dir>:
#   lib/ftbtv-fake.jar, lib/ftbtv-fake-dep.jar, app.properties
# Usage: make-fake-stage.sh <out_dir>     (needs a JDK >= 17: $JAVA_HOME or javac on the PATH)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="${1:?usage: make-fake-stage.sh <out_dir>}"
jdk="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
rm -rf "$out"; mkdir -p "$out/lib" "$out/classes"
"$jdk/bin/javac" --release 17 -d "$out/classes" "$here"/fake-app/src/*.java
( cd "$out/classes" && "$jdk/bin/jar" cf ../lib/ftbtv-fake-dep.jar app/ftbtv/desktop/FakeDep.class \
  && "$jdk/bin/jar" cf ../lib/ftbtv-fake.jar app/ftbtv/desktop/MainKt*.class )
rm -rf "$out/classes"
version_code=$(sed -n 's/^versionCode=//p' "$here/../../version.properties")
version_name=$(sed -n 's/^versionName=//p' "$here/../../version.properties")
cat > "$out/app.properties" <<PROPS
mainClass=app.ftbtv.desktop.MainKt
classpath=ftbtv-fake.jar;ftbtv-fake-dep.jar
versionCode=${version_code:-1}
versionName=${version_name:-0.0.0}
jvmOptions=-Xmx256m -Dftbtv.smoke.seconds=8
PROPS
echo "fake stage -> $out"
