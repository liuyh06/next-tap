#!/bin/sh
# Run the in-memory tests on an already connected Android device, without installing the app.
set -eu
cd "$(dirname "$0")/.."
jdk=${ANDROID_BUILD_JAVA:-/usr/lib/jvm/java-17-openjdk/bin}
sdk=.android-tools
out=build/history-test
mkdir -p "$out/classes"
"$jdk/javac" --release 11 -cp "$sdk/android.jar" -d "$out/classes" \
    app/src/dev/local/predict/HistoryStore.java app/src/dev/local/predict/HistoryBackup.java \
    app/src/dev/local/predict/Predictor.java app/src/dev/local/predict/LiveStats.java \
    app/src/dev/local/predict/UsageEngine.java app/src/dev/local/predict/Feedback.java app/src/dev/local/predict/Replay.java app/src/dev/local/predict/Decision*.java app/src/dev/local/predict/Comparison.java tests/HistoryTest.java
"$jdk/java" -cp "$sdk/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$sdk/android.jar" \
    --output "$out/history.jar" "$out"/classes/dev/local/predict/*.class
remote=/data/local/tmp/next-tap-history-test-$$.jar
adb push "$out/history.jar" "$remote"
trap 'adb shell rm -f "$remote"' EXIT
adb shell "chmod 444 $remote && CLASSPATH=$remote app_process /system/bin dev.local.predict.HistoryTest"
