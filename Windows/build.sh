#!/usr/bin/env bash
# Compiles the sources with the Kotlin compiler kept in lib/.
set -u
cd "$(dirname "$0")"
JAVA="${JAVA_HOME:-/c/Program Files/Zulu/zulu-21}/bin/java"
COMPILER_CP='lib/kotlin-compiler-embeddable-2.1.21.jar;lib/kotlin-stdlib-2.1.21.jar;lib/kotlin-reflect-2.1.21.jar;lib/kotlin-script-runtime-2.1.21.jar;lib/trove4j-1.0.20200330.jar;lib/kotlinx-coroutines-core-jvm-1.8.1.jar;lib/annotations-13.0.jar'
ROOT="$(pwd -W 2>/dev/null || pwd)"
rm -rf build/classes
"$JAVA" -Xmx1500m -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -nowarn -jvm-target 21 \
  -classpath 'lib/kotlin-stdlib-2.1.21.jar;lib/json-20240303.jar' \
  -d "$ROOT/build/classes" "$ROOT/src/main/kotlin"
