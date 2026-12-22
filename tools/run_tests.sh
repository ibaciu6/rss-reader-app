#!/usr/bin/env bash
# Compile check + pure-policy JVM tests (framework-only app).
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$PWD/toolchain/jdk}"
SDK="${ANDROID_HOME:-$PWD/toolchain/android-sdk}"
"$PWD/toolchain/kotlinc/bin/kotlinc" -classpath "$SDK/platforms/android-34/android.jar" \
  -jvm-target 17 -d /tmp/reader-classes.jar \
  app/src/main/java/ro/ibaciu/reader/FeedEngine.kt \
  app/src/main/java/ro/ibaciu/reader/ImageLoader.kt \
  app/src/main/java/ro/ibaciu/reader/MainActivity.kt
echo "compile OK"
"$PWD/toolchain/kotlinc/bin/kotlinc" -classpath /tmp/reader-classes.jar \
  -jvm-target 17 -d /tmp/reader-test-classes.jar \
  app/src/test/java/ro/ibaciu/reader/PolicyTest.kt
"$JAVA_HOME/bin/java" \
  -cp "/tmp/reader-test-classes.jar:/tmp/reader-classes.jar:$PWD/toolchain/kotlinc/lib/kotlin-stdlib.jar" \
  ro.ibaciu.reader.PolicyTestKt
