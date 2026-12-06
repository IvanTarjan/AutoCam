#!/bin/zsh
# Build camview.apk without Gradle. Usage: ./build.sh
set -e
cd "${0:A:h}"
sdk=~/Library/Android/sdk
bt=$sdk/build-tools/35.0.0
jar=$sdk/platforms/android-35/android.jar
rm -rf out && mkdir -p out/classes
$bt/aapt2 compile --dir res -o out/res.zip
$bt/aapt2 link -o out/base.apk -I $jar --manifest AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 29 --java out/gen out/res.zip
javac -source 8 -target 8 -cp $jar -d out/classes src/org/headunit/camview/*.java out/gen/org/headunit/camview/R.java 2>&1 | grep -v "^Note\|warning" || true
d8 --lib $jar --min-api 26 --output out out/classes/org/headunit/camview/*.class
(cd out && cp base.apk unsigned.apk && zip -q unsigned.apk classes.dex)
$bt/zipalign -f 4 out/unsigned.apk out/aligned.apk
[[ -f debug.keystore ]] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=camview debug" >/dev/null 2>&1
$bt/apksigner sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android --out camview.apk out/aligned.apk
ls -l camview.apk
