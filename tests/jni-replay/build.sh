#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

if (( $# < 1 || $# > 2 )); then
    printf 'Usage: REPLAY_ABI=x86_64|x86|arm64-v8a|armeabi-v7a %s OUTPUT_DIR [REFERENCE_SO]\n' "$0" >&2
    exit 2
fi
src=$(realpath -- "$(dirname -- "$0")")
root=$(realpath -- "$src/../..")
out=$1
abi=${REPLAY_ABI:-x86_64}
case "$abi" in
    x86_64) target=x86_64-linux-android; soname=libjni_unbundled_latinimegoogle.so ;;
    x86) target=i686-linux-android; soname=libjni_unbundled_latinimegoogle.so ;;
    arm64-v8a) target=aarch64-linux-android; soname=libjni_latinimegoogle.so ;;
    armeabi-v7a) target=armv7a-linux-androideabi; soname=libjni_latinimegoogle.so ;;
    *) printf 'Unsupported replay ABI: %s\n' "$abi" >&2; exit 2 ;;
esac
tools="$ANDROID_HOME/build-tools/35.0.0"
platform="$ANDROID_HOME/platforms/android-28/android.jar"
mkdir -p "$out"
work=$(mktemp -d "$out/.build.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work/"{classes,assets,"lib/$abi"}
cp "$root/java/res/raw/main_en.dict" "$work/assets/"
library="$work/lib/$abi/$soname"
if (( $# == 1 )); then
    native="$root/native/jni"
    source_list=$(python3 - "$native" <<'PY'
import pathlib, re, sys

root = pathlib.Path(sys.argv[1])
bp = (root / "Android.bp").read_text()
for name in ("LATIN_IME_CORE_SRC_FILES", "libjni_latinime"):
    block = re.search(r'name: "' + name + r'",.*?srcs: \[(.*?)\]', bp, re.S)[1]
    sources = re.findall(r'^\s*"([^"\n]+\.cpp)",\s*$', block, re.M)
    assert sources and all((root / path).is_file() for path in sources), name
    print(*(root / path for path in sources), sep="\n")
PY
    )
    mapfile -t sources <<< "$source_list"
    clang="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/${target}28-clang++"
    "$clang" -std=c++17 -O2 -ffp-contract=off -fPIC -shared -static-libstdc++ \
        -fno-exceptions -fno-rtti -Wl,--no-undefined,-soname,"$soname" \
        -I"$native/src" "${sources[@]}" -llog -o "$library"
else
    cp -- "$2" "$library"
fi
javac --release 8 -cp "$platform" -d "$work/classes" "$src"/*/*.java "$src"/*/*/*.java
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --lib "$platform" --min-api 28 --output "$work" "$work/classes.jar"
"$tools/aapt" package -M "$src/AndroidManifest.xml" -I "$platform" -F "$work/unsigned.apk"
(cd "$work" && zip -q -0 unsigned.apk classes.dex assets/main_en.dict "lib/$abi/$soname")
"$tools/zipalign" -p 4 "$work/unsigned.apk" "$work/aligned.apk"
key=${REPLAY_KEYSTORE:-$out/replay.p12}
if [[ ! -f "$key" ]]; then
    keytool -genkeypair -storetype PKCS12 -keystore "$key" -storepass android \
        -alias replay -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=Local LatinIME replay'
fi
"$tools/apksigner" sign --ks "$key" --ks-pass pass:android \
    --v4-signing-enabled false --out "$work/replay.apk" "$work/aligned.apk"
"$tools/apksigner" verify --min-sdk-version 28 "$work/replay.apk"
mv -- "$work/replay.apk" "$library" "$out/"
