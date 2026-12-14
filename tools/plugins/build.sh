#!/bin/bash
# Turns the complete Phone TV (one APK with everything) into what the site publishes:
#
#   PhoneTV.apk                    the complete app, unchanged: every plug-in built in
#   PhoneTV-base.apk               the same app without the processor-specific engines
#   plugins/<name>-<abi>.apk       each engine as a split of the app, per kind of processor
#                                  (the second player engine only for ARM; see engine.sh)
#   version.json                   what the app reads to update itself and to add plug-ins
#
# A plug-in is an ordinary Android split: same package, same version, same signing key, no
# code of its own, only the native libraries. The system installer puts it in beside the
# base app and refuses it if the signiture doesn't match the base app's.
#
# Usage: tools/plugins/build.sh <complete.apk> <out dir> "<release notes>"
set -euo pipefail
FULL=$1; OUT=$2; NOTES=$3
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
BT=${ANDROID_BUILD_TOOLS:-$(ls -d /opt/android/build-tools/* | sort -V | tail -1)}
JAR=${ANDROID_JAR:-$(ls -d /opt/android/platforms/android-* | sort -V | tail -1)/android.jar}
prop() { grep "^$1=" "$ROOT/keystore.properties" | cut -d= -f2-; }
KS="$ROOT/$(prop storeFile)"
sign() { "$BT/apksigner" sign --ks "$KS" --ks-key-alias "$(prop keyAlias)" --ks-pass "pass:$(prop storePassword)" --key-pass "pass:$(prop keyPassword)" "$1"; }

PKG=$("$BT/aapt2" dump badging "$FULL" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
CODE=$("$BT/aapt2" dump badging "$FULL" | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" | head -1)
NAME=$("$BT/aapt2" dump badging "$FULL" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -1)
WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
mkdir -p "$OUT/plugins"
cp "$FULL" "$OUT/PhoneTV.apk"

# The base app: the complete one with the native libraries taken out, aligned and signed again.
cp "$FULL" "$WORK/base-unsigned.apk"
zip -q -d "$WORK/base-unsigned.apk" 'lib/*' 'META-INF/*.SF' 'META-INF/*.RSA' 'META-INF/MANIFEST.MF' >/dev/null
"$BT/zipalign" -f 4 "$WORK/base-unsigned.apk" "$OUT/PhoneTV-base.apk"
sign "$OUT/PhoneTV-base.apk"

# Which libraries belong to which plug-in.
libs_of() { case $1 in torrents) echo "libtorrent4j.so";; formats) echo "libass.so libavcodec.so libavformat.so libavutil.so libffmpegJNI.so libmedia3ext.so libswresample.so libswscale.so";; esac; }
# Which processors each plug-in is made for.
abis_of() { case $1 in engine) echo "arm64-v8a armeabi-v7a";; *) echo "arm64-v8a armeabi-v7a x86_64 x86";; esac; }
PLUGINS="formats torrents engine"

unzip -q "$FULL" 'lib/*' -d "$WORK/full"
# The second engine isn't in the complete app: its libraries come from engine.sh (checked against a known checksum).
"$ROOT/tools/plugins/engine.sh" "$WORK/engine" >/dev/null
for PLUGIN in $PLUGINS; do
  for ABI in $(abis_of $PLUGIN); do
    D="$WORK/$PLUGIN-$ABI"; mkdir -p "$D/lib/$ABI"
    if [ $PLUGIN = engine ]; then cp "$WORK/engine/$ABI/"*.so "$D/lib/$ABI/"
    else for L in $(libs_of $PLUGIN); do cp "$WORK/full/lib/$ABI/$L" "$D/lib/$ABI/"; done; fi
    cat > "$D/AndroidManifest.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="$PKG" split="$PLUGIN" android:versionCode="$CODE" android:versionName="$NAME">
    <application android:hasCode="false" />
</manifest>
XML
    "$BT/aapt2" link -o "$D/split.apk" --manifest "$D/AndroidManifest.xml" -I "$JAR" --min-sdk-version 25 --target-sdk-version 35
    (cd "$D" && zip -q -r split.apk lib)
    "$BT/zipalign" -f 4 "$D/split.apk" "$OUT/plugins/$PLUGIN-$ABI.apk"
    sign "$OUT/plugins/$PLUGIN-$ABI.apk"
  done
done
rm -f "$OUT"/*.idsig "$OUT"/plugins/*.idsig

SITE=https://zgenmedia.github.io/phone-tv/downloads
sha() { sha256sum "$1" | cut -d' ' -f1; }
{
  echo "{"
  echo "  \"versionCode\": $CODE,"
  echo "  \"versionName\": \"$NAME\","
  echo "  \"apkUrl\": \"$SITE/PhoneTV.apk\","
  echo "  \"sha256\": \"$(sha "$OUT/PhoneTV.apk")\","
  echo "  \"baseApp\": {\"url\": \"$SITE/PhoneTV-base.apk\", \"sha256\": \"$(sha "$OUT/PhoneTV-base.apk")\"},"
  echo "  \"plugIns\": {"
  LAST_P=${PLUGINS##* }
  for PLUGIN in $PLUGINS; do
    echo "    \"$PLUGIN\": {"
    A=$(abis_of $PLUGIN); LAST_A=${A##* }
    for ABI in $A; do
      [ $ABI = $LAST_A ] && C="" || C=","
      echo "      \"$ABI\": {\"url\": \"$SITE/plugins/$PLUGIN-$ABI.apk\", \"sha256\": \"$(sha "$OUT/plugins/$PLUGIN-$ABI.apk")\"}$C"
    done
    [ $PLUGIN = $LAST_P ] && echo "    }" || echo "    },"
  done
  echo "  },"
  echo "  \"notes\": \"$NOTES\""
  echo "}"
} > "$OUT/version.json"
ls -la "$OUT" "$OUT/plugins" | awk '{print $5, $9}'
