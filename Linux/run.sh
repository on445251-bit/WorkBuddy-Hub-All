#!/usr/bin/env bash
# Runs the compiled classes without packaging them, for development.
set -eu
cd "$(dirname "$0")"

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) SEP=';' ;;
  *) SEP=':' ;;
esac

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
else
  JAVA=java
fi

exec "$JAVA" \
  -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
  -cp "build/classes${SEP}lib/kotlin-stdlib-2.1.21.jar${SEP}lib/json-20240303.jar" \
  com.wbhub.linux.MainKt "$@"
