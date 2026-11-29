#!/usr/bin/env bash
# Builds what ships: a single jar, a launcher, a systemd unit, and a tarball.
#
# No jpackage: that produces a native image for the machine that runs it, and
# this project is built on one OS and deployed on another. A jar plus a launcher
# runs anywhere a JRE 21+ exists, which on Linux is one apt/dnf install away.
set -eu
cd "$(dirname "$0")"

JAR_TOOL="${JAVA_HOME:+$JAVA_HOME/bin/jar}"
JAR_TOOL="${JAR_TOOL:-jar}"

./build.sh

# One jar instead of three: the launcher then has a single classpath entry, and
# a copy of it runs with nothing but a JRE beside it.
rm -rf build/fat
mkdir -p build/fat
cp -r build/classes/. build/fat/
( cd build/fat && unzip -q -o ../../lib/kotlin-stdlib-2.1.21.jar && unzip -q -o ../../lib/json-20240303.jar )
rm -f build/fat/module-info.class build/fat/META-INF/versions/9/module-info.class
"$JAR_TOOL" --create --file build/wbhub.jar --main-class com.wbhub.linux.MainKt -C build/fat .

DIST=build/dist/workbuddy-hub
rm -rf build/dist
mkdir -p "$DIST"
cp build/wbhub.jar "$DIST/"
cp dist/wbhub dist/install.sh dist/workbuddy-hub.service "$DIST/"
cp README.md LICENSE "$DIST/"
chmod +x "$DIST/wbhub" "$DIST/install.sh"

tar -czf build/dist/workbuddy-hub-1.0.0.tar.gz -C build/dist workbuddy-hub

echo
echo "ready:"
echo "  build/dist/workbuddy-hub/            (目录，可直接运行)"
echo "  build/dist/workbuddy-hub-1.0.0.tar.gz"
du -sh build/dist/workbuddy-hub build/wbhub.jar
