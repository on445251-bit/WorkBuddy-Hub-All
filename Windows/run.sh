#!/usr/bin/env bash
cd "$(dirname "$0")"
exec "/c/Program Files/Zulu/zulu-21/bin/java" -cp 'build/wbhub.jar;lib/kotlin-stdlib-2.1.21.jar;lib/json-20240303.jar' com.wbhub.win.MainKt "$@"
