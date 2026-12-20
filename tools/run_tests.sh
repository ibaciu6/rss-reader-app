#!/usr/bin/env bash
# Compile check (framework-only app; logic tests land with the first PRs).
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$PWD/toolchain/jdk}"
SDK="${ANDROID_HOME:-$PWD/toolchain/android-sdk}"
"$PWD/toolchain/kotlinc/bin/kotlinc" -classpath "$SDK/platforms/android-34/android.jar" \
  -jvm-target 17 -d /tmp/reader-classes.jar \
  app/src/main/java/ro/ibaciu/reader/FeedEngine.kt \
  app/src/main/java/ro/ibaciu/reader/MainActivity.kt
echo "compile OK"
