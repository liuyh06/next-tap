#!/bin/sh
set -eu
cd "$(dirname "$0")"
java_home=${ANDROID_BUILD_JAVA:-/usr/lib/jvm/java-17-openjdk/bin}
sdk=.android-tools
remote=/data/local/tmp/app-predict-build
mkdir -p build/gen build/classes build/dex build/device
adb shell mkdir -p "$remote"
for artifact in "$sdk"/aapt-device/*; do
    cp -L "$artifact" build/device/
done
adb push build/device/. "$remote/" >/dev/null
adb push "$sdk/android.jar" "$remote/android.jar" >/dev/null
adb push app/AndroidManifest.xml "$remote/AndroidManifest.xml" >/dev/null
adb push app/res "$remote/" >/dev/null
adb shell chmod 755 "$remote/aapt"
adb shell "cd $remote && LD_LIBRARY_PATH=$remote ./aapt package -f -m -J . -S res -M AndroidManifest.xml -I android.jar -F resources.apk"
adb pull "$remote/resources.apk" build/resources.apk >/dev/null
adb pull "$remote/dev/local/predict/R.java" build/gen/R.java >/dev/null
"$java_home/javac" --release 11 -cp "$sdk/android.jar" -d build/classes build/gen/R.java app/src/dev/local/predict/*.java
"$java_home/java" -cp "$sdk/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$sdk/android.jar" --output build/dex build/classes/dev/local/predict/*.class
python3 tools/pack.py build/resources.apk build/dex/classes.dex build/unsigned.apk
if [ ! -f "$sdk/local-debug.p12" ]; then
    "$java_home/keytool" -genkeypair -keystore "$sdk/local-debug.p12" -storetype PKCS12 -storepass android \
        -alias local-debug -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=Local App Predictor Debug"
fi
"$java_home/java" -cp "$sdk/apksig.jar" tools/Sign.java "$sdk/local-debug.p12" build/unsigned.apk build/app-predictor.apk
