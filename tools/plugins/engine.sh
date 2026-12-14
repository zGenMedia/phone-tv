#!/bin/bash
# Gets the second player engine (mpv, with its own FFmpeg) ready to go into the "engine" plug-in.
#
# The libraries come from the libmpv build published on Maven Central by the Findroid project
# (dev.jdtech.mpv:libmpv, GPL-3.0, the same licence as Phone TV), checked against the checksum
# below. Its FFmpeg libraries have the same file names as the ones in the "formats" plug-in but
# are a diffrent build, and two files of one name can't sit side by side in an app, so each is
# renamed (libavcodec.so becomes libmpv_avcodec.so) and libmpv is told the new names. Nothing
# else in them changes.
#
# Usage: tools/plugins/engine.sh <out dir>     (writes <out dir>/<abi>/*.so)
set -euo pipefail
OUT=$1
VERSION=1.1.0
SHA256=$(cat "$(dirname "$0")/engine.sha256")
ABIS="arm64-v8a armeabi-v7a"
CACHE=${XDG_CACHE_HOME:-$HOME/.cache}/phonetv-engine/$VERSION
mkdir -p "$CACHE"
AAR="$CACHE/libmpv-$VERSION.aar"
if [ ! -s "$AAR" ] || [ "$(sha256sum "$AAR" | cut -d' ' -f1)" != "$SHA256" ]; then
  for MIRROR in https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2; do
    curl -fsSL -o "$AAR" "$MIRROR/dev/jdtech/mpv/libmpv/$VERSION/libmpv-$VERSION.aar" && break || true
  done
fi
[ "$(sha256sum "$AAR" | cut -d' ' -f1)" = "$SHA256" ] || { echo "libmpv $VERSION doesn't match its checksum" >&2; exit 1; }
command -v patchelf >/dev/null || { echo "patchelf is needed (pip install patchelf)" >&2; exit 1; }

RENAME="avcodec avdevice avfilter avformat avutil swresample swscale c++_shared"
WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
unzip -q "$AAR" 'jni/*' -d "$WORK"
for ABI in $ABIS; do
  D="$OUT/$ABI"; rm -rf "$D"; mkdir -p "$D"
  for F in "$WORK/jni/$ABI"/*.so; do
    N=$(basename "$F" .so); N=${N#lib}
    case " $RENAME " in *" $N "*) cp "$F" "$D/libmpv_$N.so"; patchelf --set-soname "libmpv_$N.so" "$D/libmpv_$N.so";; *) cp "$F" "$D/lib$N.so";; esac
  done
  for F in "$D"/*.so; do
    NEEDED=" $(patchelf --print-needed "$F" | tr '\n' ' ') "
    ARGS=()
    for N in $RENAME; do
      case "$NEEDED" in *" lib$N.so "*) ARGS+=(--replace-needed "lib$N.so" "libmpv_$N.so");; esac
    done
    [ ${#ARGS[@]} -gt 0 ] && patchelf "${ARGS[@]}" "$F"
  done
  # Every reference to an old name is gone, or the engine would load the other plug-in's FFmpeg.
  for F in "$D"/*.so; do
    for N in $RENAME; do
      if patchelf --print-needed "$F" | tr '\n' ' ' | grep -q "\(^\| \)lib$N.so "; then echo "$F still needs lib$N.so" >&2; exit 1; fi
    done
  done
done
ls -la "$OUT"/*/ | awk '{print $5, $9}'
