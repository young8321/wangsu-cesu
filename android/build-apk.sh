#!/bin/bash
# 手工构建脚本（aapt2 + kotlinc + d8 + apksigner，不依赖 Gradle）
# 前置：JDK 17、Android SDK（build-tools 34.0.0、platforms/android-34）、kotlinc
# 可用环境变量覆盖路径：JAVA_HOME、ANDROID_SDK、KOTLINC_HOME
set -e
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/jdk17}"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_SDK:-$HOME/workspace/android-sdk}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
KOTLINC_HOME="${KOTLINC_HOME:-$HOME/workspace/kotlinc}"
KOTLINC="$KOTLINC_HOME/bin/kotlinc"
KOTLIN_STDLIB="$KOTLINC_HOME/lib/kotlin-stdlib.jar"

VERSION_CODE="${VERSION_CODE:-29}"
VERSION_NAME="${VERSION_NAME:-3.8}"
BUILD=build-manual
OUT="${OUT:-wangsu-cesu-v${VERSION_CODE}.apk}"

rm -rf "$BUILD"
mkdir -p "$BUILD/res-compiled" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"

echo "== aapt2 compile =="
"$BT/aapt2" compile --dir app/src/main/res -o "$BUILD/res-compiled/res.zip"

echo "== aapt2 link =="
"$BT/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --java "$BUILD/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  -o "$BUILD/unsigned.apk" \
  "$BUILD/res-compiled/res.zip"

echo "== kotlinc =="
javac -cp "$ANDROID_JAR" -d "$BUILD/classes" $(find "$BUILD/gen" -name "*.java")
"$KOTLINC" -cp "$ANDROID_JAR:$BUILD/classes" -d "$BUILD/classes" \
  app/src/main/java/com/yang/speedtest/*.kt

echo "== d8 =="
"$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" --output "$BUILD/dex" \
  $(find "$BUILD/classes" -name "*.class") "$KOTLIN_STDLIB"

echo "== package =="
cd "$BUILD"
cp unsigned.apk packaged.apk
zip -q packaged.apk -j dex/classes.dex
"$BT/zipalign" -f 4 packaged.apk aligned.apk

# 签名：需要自备 keystore（speedtest-release.keystore）和 keystore.properties，
# 两者都已被 .gitignore 排除，不在仓库里。没有签名材料时只产出未签名包。
if [ -f ../speedtest-release.keystore ] && [ -f ../keystore.properties ]; then
  echo "== sign =="
  STORE_PASS=$(grep storePassword ../keystore.properties | cut -d= -f2)
  KEY_ALIAS=$(grep keyAlias ../keystore.properties | cut -d= -f2)
  "$BT/apksigner" sign \
    --ks ../speedtest-release.keystore \
    --ks-pass "pass:$STORE_PASS" \
    --key-pass "pass:$STORE_PASS" \
    --ks-key-alias "${KEY_ALIAS:-speedtest}" \
    --out "$OUT" \
    aligned.apk
  "$BT/apksigner" verify --verbose "$OUT"
else
  echo "== 未找到签名材料，输出未签名包（不可直接安装） =="
  cp aligned.apk "$OUT"
fi
ls -la "$OUT"
echo DONE
