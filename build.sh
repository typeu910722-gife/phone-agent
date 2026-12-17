#!/bin/bash
# 不用 Gradle 的最小建置腳本。需要：JDK、Android SDK 的 build-tools 與 platform（android.jar）。
#   ANDROID_HOME=/path/to/sdk ./build.sh
# 也可以直接指定 BUILD_TOOLS 與 ANDROID_JAR。產出：build/PhoneAgent.apk
set -euo pipefail
cd "$(dirname "$0")"
BT="${BUILD_TOOLS:-${ANDROID_HOME:?請設定 ANDROID_HOME}/build-tools/34.0.0}"
AJ="${ANDROID_JAR:-${ANDROID_HOME}/platforms/android-34/android.jar}"
KS="${KEYSTORE:-debug.keystore}"
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
rm -rf build; mkdir -p build/gen build/cls build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml --java build/gen build/res.zip
# 注意：請勿使用匿名類別或非 static 的內部類別（JDK 21 + d8 8.2 會編譯失敗），改用 lambda 或 static 類別。
javac -Xlint:-options -nowarn -source 8 -target 8 -encoding UTF-8 -bootclasspath "$AJ" \
  -classpath "$BT/core-lambda-stubs.jar" -d build/cls $(find src build/gen -name '*.java')
"$BT/d8" --lib "$AJ" --min-api 26 --output build/dex $(find build/cls -name '*.class')
cp build/base.apk build/un.apk; zip -q -j build/un.apk build/dex/classes.dex
"$BT/zipalign" -f 4 build/un.apk build/al.apk
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias key \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=PhoneAgent" 2>/dev/null
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --out build/PhoneAgent.apk build/al.apk
"$BT/apksigner" verify build/PhoneAgent.apk && ls -la build/PhoneAgent.apk
