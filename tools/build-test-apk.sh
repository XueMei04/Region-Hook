#!/bin/bash
set -e
cd ~/workspace/Region-Hook
SDK=$HOME/Android/Sdk
BT=$SDK/build-tools/35.0.0
rm -rf /tmp/rhbuild/compiled /tmp/rhbuild/gen /tmp/rhbuild/classes /tmp/rhbuild/dex
mkdir -p /tmp/rhbuild/compiled /tmp/rhbuild/gen /tmp/rhbuild/classes /tmp/rhbuild/dex
$BT/aapt2 compile --dir app/src/main/res -o /tmp/rhbuild/compiled/res.zip
$BT/aapt2 link -o /tmp/rhbuild/resources.ap_ -I $SDK/platforms/android-34/android.jar --manifest /tmp/rhbuild/AndroidManifest.xml -A app/src/main/assets --java /tmp/rhbuild/gen /tmp/rhbuild/compiled/res.zip
find app/src/main/java /tmp/rhbuild/gen -name "*.java" > /tmp/rhbuild/sources.txt
javac --release 8 -nowarn -cp $SDK/platforms/android-34/android.jar:app/libs/api-82.jar -d /tmp/rhbuild/classes @/tmp/rhbuild/sources.txt
$BT/d8 --lib $SDK/platforms/android-34/android.jar --classpath app/libs/api-82.jar --min-api 27 --output /tmp/rhbuild/dex $(find /tmp/rhbuild/classes -name "*.class")
python3 - << 'PY'
import zipfile,shutil
shutil.copy('/tmp/rhbuild/resources.ap_','/tmp/rhbuild/app.apk')
with zipfile.ZipFile('/tmp/rhbuild/app.apk','a') as z:
    z.write('/tmp/rhbuild/dex/classes.dex','classes.dex')
    z.write('/home/hatch/workspace/Region-Hook/app/src/main/resources/META-INF/xposed/scope.list','META-INF/xposed/scope.list')
PY
$BT/zipalign -f -p 4 /tmp/rhbuild/app.apk /tmp/rhbuild/aligned.apk
mkdir -p dist
$BT/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --key-pass pass:android --out dist/Region-Hook-1.0-test.apk /tmp/rhbuild/aligned.apk
$BT/apksigner verify dist/Region-Hook-1.0-test.apk
sha256sum dist/Region-Hook-1.0-test.apk
ls -lh dist/Region-Hook-1.0-test.apk
