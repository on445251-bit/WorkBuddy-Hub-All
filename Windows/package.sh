#!/usr/bin/env bash
# Builds everything that ships: the dev jar, the icon, the single-file jar the
# packaged app runs from, and the app image that carries its own runtime.
set -eu
cd "$(dirname "$0")"

JDK="${JAVA_HOME:-/c/Program Files/Zulu/zulu-21}"
JAVA="$JDK/bin/java"
JAR="$JDK/bin/jar"
JPACKAGE="$JDK/bin/jpackage"

./build.sh
"$JAR" --create --file build/wbhub.jar --main-class com.wbhub.win.MainKt -C build/classes .

# The window, the tray and the shortcut all show the same mark, drawn once.
"$JAVA" tools/MakeIcon.java build/icon.ico

# One jar instead of three: the packaged app then has a single classpath entry,
# and a copy of it can be run with nothing but a JRE beside it.
rm -rf build/fat build/jp-in
mkdir -p build/fat build/jp-in
cp -r build/classes/. build/fat/
( cd build/fat && unzip -q -o ../../lib/kotlin-stdlib-2.1.21.jar && unzip -q -o ../../lib/json-20240303.jar )
rm -f build/fat/module-info.class build/fat/META-INF/versions/9/module-info.class
"$JAR" --create --file build/jp-in/wbhub-fat.jar --main-class com.wbhub.win.MainKt -C build/fat .

# jdk.crypto.ec is not pulled in on its own, and without it every TLS handshake
# to the upstream fails with handshake_failure — an error that says nothing
# about a missing module.
rm -rf build/dist
"$JPACKAGE" \
  --type app-image \
  --name WorkBuddyHub \
  --app-version 1.0.0 \
  --vendor "WorkBuddy Hub" \
  --description "本机 OpenAI 兼容端点" \
  --input build/jp-in \
  --main-jar wbhub-fat.jar \
  --main-class com.wbhub.win.MainKt \
  --icon build/icon.ico \
  --dest build/dist \
  --add-modules java.base,java.desktop,java.logging,java.naming,jdk.crypto.ec \
  --java-options "-Xmx384m" \
  --java-options "-Dfile.encoding=UTF-8"

echo
echo "ready: build/dist/WorkBuddyHub/WorkBuddyHub.exe"
du -sh build/dist/WorkBuddyHub
