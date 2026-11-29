#!/usr/bin/env bash
# Compiles the sources with the Kotlin compiler kept in lib/.
#
# No Gradle and no network: the compiler and its dependencies ship with the
# project, so a build works on a machine that has a JDK and nothing else.
set -eu
cd "$(dirname "$0")"

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) SEP=';' ;;
  *) SEP=':' ;;
esac

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
elif command -v java >/dev/null 2>&1; then
  JAVA="$(command -v java)"
else
  echo "需要 JDK 21 或更新版本（设置 JAVA_HOME 或把 java 放进 PATH）" >&2
  exit 1
fi

COMPILER_CP="lib/kotlin-compiler-embeddable-2.1.21.jar${SEP}lib/kotlin-stdlib-2.1.21.jar${SEP}lib/kotlin-reflect-2.1.21.jar${SEP}lib/kotlin-script-runtime-2.1.21.jar${SEP}lib/trove4j-1.0.20200330.jar${SEP}lib/kotlinx-coroutines-core-jvm-1.8.1.jar${SEP}lib/annotations-13.0.jar"
RUNTIME_CP="lib/kotlin-stdlib-2.1.21.jar${SEP}lib/json-20240303.jar"

rm -rf build/classes
mkdir -p build/classes

"$JAVA" -Xmx1500m -cp "$COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -nowarn -jvm-target 21 \
  -classpath "$RUNTIME_CP" \
  -d build/classes src/main/kotlin

echo "compiled to build/classes"
