#!/bin/bash
# Build File Pilot into a signed APK on this phone, no Gradle, no Android Studio.
# Java 21 is broken in this sandbox (JIT cannot map executable pages), so every
# Java step runs on the Java 17 runtime that is installed and working.
set -euo pipefail
P=$(cd "$(dirname "$0")" && pwd)
J17=/usr/lib/jvm/java-17-openjdk/bin
ECJ=/root/.buddy/work/tools/ecj.jar
SDK_JAR=/root/.buddy/work/tools/android-34.jar
BT=/root/.buddy/work/tools/android-15
OUT=$P/build

prop() { sed -n "s/^$1=//p" "$P/app.properties" 2>/dev/null | head -1; }
VCODE=$(prop versionCode); VCODE=${VCODE:-1}
VNAME=$(prop versionName); VNAME=${VNAME:-1.0}
MINSDK=$(prop minSdk); MINSDK=${MINSDK:-26}
TARGETSDK=$(prop targetSdk); TARGETSDK=${TARGETSDK:-34}

[ -f "$SDK_JAR" ] || { echo "android platform jar missing: $SDK_JAR" >&2; exit 1; }
[ -f "$ECJ" ] || { echo "ecj.jar missing: $ECJ" >&2; exit 1; }

rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "1/5 Resources"
RES=()
if [ -d "$P/res" ] && [ -n "$(ls -A "$P/res")" ]; then
  aapt2 compile --dir "$P/res" -o "$OUT/res.zip"
  RES=("$OUT/res.zip")
fi
aapt2 link -I "$SDK_JAR" --manifest "$P/AndroidManifest.xml" \
  --min-sdk-version "$MINSDK" --target-sdk-version "$TARGETSDK" \
  --version-code "$VCODE" --version-name "$VNAME" \
  --java "$OUT/gen" -o "$OUT/base.apk" "${RES[@]}"

echo "2/5 Java (ecj)"
LIBS=""
if [ -d "$P/libs" ] && [ -n "$(ls -A "$P/libs" 2>/dev/null)" ]; then
  LIBS=$(find "$P/libs" -name '*.jar' | tr '\n' ':')
fi
"$J17/java" -jar "$ECJ" -source 8 -target 8 \
  -classpath "$SDK_JAR:$LIBS" -encoding UTF-8 -nowarn \
  -d "$OUT/classes" $(find "$P/java" "$OUT/gen" -name '*.java')

echo "3/5 Dex (d8)"
# Library jars are stripped of META-INF and module-info so d8 only sees real classes.
LIBJARS=""
if [ -n "$LIBS" ]; then
  mkdir -p "$OUT/libdex"
  python3 - "$P/libs" "$OUT/libdex" <<'PY'
import sys, os, zipfile
src, dst = sys.argv[1], sys.argv[2]
for name in sorted(os.listdir(src)):
    if not name.endswith(".jar"):
        continue
    with zipfile.ZipFile(os.path.join(src, name)) as zin, zipfile.ZipFile(os.path.join(dst, name), "w") as zout:
        for item in zin.infolist():
            n = item.filename
            if n.endswith("/") or n.startswith("META-INF/") or n.endswith("module-info.class"):
                continue
            zout.writestr(zipfile.ZipInfo(n, date_time=(1980, 1, 1, 0, 0, 0)), zin.read(n))
PY
  LIBJARS=$(find "$OUT/libdex" -name '*.jar')
fi
PATH="$J17:$PATH" "$BT/d8" --release --min-api "$MINSDK" --lib "$SDK_JAR" \
  --output "$OUT/dex" $(find "$OUT/classes" -name '*.class') $LIBJARS

echo "4/5 Package"
python3 - "$OUT/base.apk" "$OUT/dex/classes.dex" "$OUT/aligned.apk" <<'EOF'
import sys, zipfile
src, dex, dst = sys.argv[1:]
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w") as zout:
    entries = [(i, zin.read(i.filename)) for i in zin.infolist()]
    entries.append((zipfile.ZipInfo("classes.dex"), open(dex, "rb").read()))
    entries[-1][0].compress_type = zipfile.ZIP_DEFLATED
    # slf4j (used by the RAR reader) finds its no-op provider through this resource.
    entries.append((zipfile.ZipInfo("META-INF/services/org.slf4j.spi.SLF4JServiceProvider"),
                    b"org.slf4j.nop.NOPServiceProvider\n"))
    entries[-1][0].compress_type = zipfile.ZIP_DEFLATED
    for info, data in entries:
        out = zipfile.ZipInfo(info.filename, date_time=info.date_time)
        out.compress_type = info.compress_type
        out.external_attr = info.external_attr
        if out.compress_type == zipfile.ZIP_STORED:
            start = zout.fp.tell() + 30 + len(out.filename.encode())
            out.extra = b"\0" * ((-start) % 4)
        zout.writestr(out, data)
EOF

echo "5/5 Align + sign"
if [ ! -f "$P/filepilot.keystore" ]; then
  PASS=$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)
  "$J17/keytool" -genkeypair -keystore "$P/filepilot.keystore" -alias filepilot \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$PASS" -keypass "$PASS" -dname "CN=File Pilot" >/dev/null 2>&1
  printf '%s\n' "$PASS" > "$P/filepilot.pass"
  chmod 600 "$P/filepilot.pass"
fi
PASS=$(cat "$P/filepilot.pass")
/usr/bin/zipalign -f -p 4 "$OUT/aligned.apk" "$OUT/aligned4.apk"
PATH="$J17:$PATH" "$BT/apksigner" sign --ks "$P/filepilot.keystore" --ks-key-alias filepilot \
  --ks-pass "pass:$PASS" --key-pass "pass:$PASS" --v1-signing-enabled false --v2-signing-enabled true \
  --out "$OUT/app.apk" "$OUT/aligned4.apk"
PATH="$J17:$PATH" "$BT/apksigner" verify --print-certs "$OUT/app.apk" | head -5
ls -la "$OUT/app.apk"
echo "Built $OUT/app.apk"
