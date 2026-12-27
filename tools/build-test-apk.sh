#!/bin/bash
# Region Hook test APK builder.
# Manual aapt2/javac/d8 pipeline (Gradle daemon cannot run in this VM).
# Output: dist/debug.apk, debug-signed, version 1.0.
set -euo pipefail
cd "$(dirname "$0")/.."
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$SDK/build-tools/35.0.0
ANDROID_JAR=$SDK/platforms/android-36/android.jar
WORK=/tmp/rhbuild
rm -rf "$WORK"
mkdir -p "$WORK/compiled" "$WORK/gen" "$WORK/classes" "$WORK/dex" dist

# aapt2 needs package/version/sdk in the manifest; the source manifest keeps
# them in build.gradle, so inject them into a build copy every run.
python3 - << 'PY'
import pathlib
src = pathlib.Path('app/src/main/AndroidManifest.xml').read_text()
src = src.replace('<manifest ', '<manifest package="com.regionhook.app" '
                  'android:versionCode="1" android:versionName="1.0" ', 1)
src = src.replace('<application',
                  '<uses-sdk android:minSdkVersion="27" android:targetSdkVersion="34" />\n    <application', 1)
pathlib.Path('/tmp/rhbuild/AndroidManifest.xml').write_text(src)
PY

"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/compiled/res.zip"
"$BT/aapt2" link -o "$WORK/resources.ap_" -I "$ANDROID_JAR" \
  --manifest "$WORK/AndroidManifest.xml" -A app/src/main/assets \
  --java "$WORK/gen" "$WORK/compiled/res.zip"

find app/src/main/java "$WORK/gen" -name "*.java" > "$WORK/sources.txt"
javac --release 11 -nowarn \
  -cp "$ANDROID_JAR:app/libs/api-82.jar:app/libs/libxposed-api-102.jar:app/vendor/liquidglass.jar:/tmp/kotlin-stdlib.jar" \
  -d "$WORK/classes" @"$WORK/sources.txt"

"$BT/d8" --lib "$ANDROID_JAR" \
  --classpath app/libs/api-82.jar --classpath app/libs/libxposed-api-102.jar \
  --min-api 27 --output "$WORK/dex" $(find "$WORK/classes" -name "*.class") app/vendor/liquidglass.jar /tmp/kotlin-stdlib.jar

python3 - << 'PY'
import pathlib, shutil, zipfile
shutil.copy('/tmp/rhbuild/resources.ap_', '/tmp/rhbuild/app.apk')
with zipfile.ZipFile('/tmp/rhbuild/app.apk', 'a') as z:
    z.write('/tmp/rhbuild/dex/classes.dex', 'classes.dex')
    # Liquid Glass:
    # merged dex + native libs from the official root-xposed release.
    for dex in sorted(pathlib.Path('app/vendor/liquidglass').glob('classes*.dex')):
        z.write(dex, dex.name)
    assets = pathlib.Path('app/vendor/liquidglass/assets')
    if assets.exists():
        for f in assets.rglob('*'):
            if f.is_file():
                z.write(f, 'assets/' + str(f.relative_to(assets)))
    for lib in pathlib.Path('app/vendor/liquidglass/lib').rglob('*.so'):
        z.write(lib, 'lib/' + lib.parent.name + '/' + lib.name)
    for f in pathlib.Path('app/src/main/resources/META-INF/xposed').iterdir():
        z.write(f, 'META-INF/xposed/' + f.name)
PY

"$BT/zipalign" -f -p 4 "$WORK/app.apk" "$WORK/aligned.apk"
"$BT/apksigner" sign --ks ~/.android/debug.keystore \
  --ks-pass pass:android --key-pass pass:android \
  --out dist/debug.apk "$WORK/aligned.apk"
"$BT/apksigner" verify dist/debug.apk
"$BT/aapt2" dump badging dist/debug.apk | sed -n '1,3p'
unzip -p dist/debug.apk assets/xposed_init
sha256sum dist/debug.apk
ls -lh dist/debug.apk
