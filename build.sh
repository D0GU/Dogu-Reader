#!/usr/bin/env bash
# Builds build/PalmaReader.apk without Gradle:
# aapt2 (resources, assets) -> javac -> d8 (dex) -> zip -> zipalign -> apksigner.
# The signing key is made on the first build. Keep keystore/: updates must be signed with the same key.
set -euo pipefail
cd "$(dirname "$(realpath "$0")")"
export JAVA_HOME=${JAVA_HOME:-$HOME/.local/opt/jdk21}
export PATH="$JAVA_HOME/bin:$PATH"
SDK=${ANDROID_HOME:-$HOME/.local/opt/android-sdk}
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
JAR=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar
VERSION_CODE=${VERSION_CODE:-$(( $(git rev-list --count HEAD 2>/dev/null || echo 0) + 1 ))}
VERSION_NAME=1.0.$VERSION_CODE

if [[ ! -f assets/dict.db ]]; then
  WN=$HOME/.cache/palma-reader-ref/wn.tar.gz
  [[ -s $WN ]] || { mkdir -p "$(dirname "$WN")"; curl -fsSL -o "$WN" https://wordnetcode.princeton.edu/wn3.1.dict.tar.gz; }
  python3 -I tools/make-dict.py "$WN" assets/dict.db
fi

rm -rf build/apk && mkdir -p build/apk/{gen,classes,dex}
B=build/apk
"$BT/aapt2" compile --dir res -o $B/res.zip
"$BT/aapt2" link -o $B/unsigned.apk -I "$JAR" --manifest AndroidManifest.xml -R $B/res.zip -A assets --java $B/gen \
  --min-sdk-version 30 --target-sdk-version 34 --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --auto-add-overlay
find src $B/gen -name '*.java' -print0 | xargs -0 javac -nowarn -Xlint:-options -source 17 -target 17 -encoding UTF-8 \
  -classpath "$JAR" -d $B/classes
find $B/classes -name '*.class' -print0 | xargs -0 "$BT/d8" --release --min-api 30 --lib "$JAR" --output $B/dex
python3 -I - $B/unsigned.apk $B/dex/classes.dex <<'EOF'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], "classes.dex")
EOF
"$BT/zipalign" -f -p 4 $B/unsigned.apk $B/aligned.apk
if [[ ! -f keystore/reader.jks ]]; then
  (umask 077; mkdir -p keystore; head -c 24 /dev/urandom | base64 | tr -d '/+=\n' > keystore/password)
  keytool -genkeypair -keystore keystore/reader.jks -alias reader -keyalg RSA -keysize 3072 -validity 10000 \
    -storepass:file keystore/password -keypass:file keystore/password -dname "CN=Palma Reader" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks keystore/reader.jks --ks-key-alias reader --ks-pass file:keystore/password \
  --out build/PalmaReader.apk $B/aligned.apk
"$BT/apksigner" verify build/PalmaReader.apk
echo "Built build/PalmaReader.apk ($VERSION_NAME, $(du -h build/PalmaReader.apk | cut -f1))"
