<!-- SPDX-License-Identifier: Apache-2.0 -->

# LatinIME gesture replay

This standalone Android instrumentation package exercises the library through the
same JNI registrations as LatinIME. It uses the bundled English dictionary and
small in-memory dictionaries. It captures the entire JNI response, including
candidate order, scores, flags, partial-commit metadata, and untouched array slots.

## Build

On Linux x86-64, use a JDK (17 or later), Python 3, `zip`, Android SDK Platform 28,
Build Tools 35.0.0, and Android NDK r27d (`27.3.13750724`). Set `ANDROID_HOME` and
`ANDROID_NDK_HOME` to the SDK and NDK directories. From the LatinIME repo root:

```bash
out=/path/to/local/replay-output
mkdir -p "$out"
export REPLAY_KEYSTORE="$out/replay.p12"
bash tests/jni-replay/build.sh "$out/replacement"
```

This produces `libjni_unbundled_latinimegoogle.so` for Android x86-64/API 28 and a
debug-signed `replay.apk` containing the same library. The APK is an instrumentation
harness, not an installable keyboard. The platform build uses the `libjni_latinime`
module in `native/jni/Android.bp`.

Set `REPLAY_ABI` to select the Android API 28 target. Use a separate output
directory for each ABI.

| `REPLAY_ABI` | Library filename |
|---|---|
| `x86_64` (default), `x86` | `libjni_unbundled_latinimegoogle.so` |
| `arm64-v8a`, `armeabi-v7a` | `libjni_latinimegoogle.so` |

```bash
REPLAY_ABI=armeabi-v7a bash tests/jni-replay/build.sh "$out/armeabi-v7a"
REPLAY_ABI=x86 bash tests/jni-replay/build.sh "$out/x86"
```

To compare against a reference library for the same ABI, build a second APK
using the same `REPLAY_ABI` and signing key. The reference is supplied locally:

```bash
bash tests/jni-replay/build.sh "$out/reference" /path/to/reference.so
```

## Run and compare

Use the same Android API 28 device or emulator, with the same ABI, for both APKs.
With the reference and replacement APKs built as above:

```bash
set -e
pkg=org.latinime.replay
for variant in reference replacement; do
    adb install -r "$out/$variant/replay.apk"
    for mode in full adaptive continuation repeated long multiword context accents edges pointers corpus combined; do
        adb shell am force-stop "$pkg"
        adb shell am instrument -w -e mode "$mode" "$pkg/com.android.inputmethod.latin.Replay"
        adb exec-out run-as "$pkg" cat files/capture.json > "$out/$variant/$mode.json"
    done
done
for capture in "$out/reference/"*.json; do
    name=${capture##*/}
    cmp "$capture" "$out/replacement/$name" || {
        python3 tests/jni-replay/compare.py "$capture" "$out/replacement/$name"
        exit 1
    }
done
```

The 12 modes contain 197 calls, including tap controls. `corpus` varies path
shape, sampling density, and timing for 16 words. `combined` covers two-pointer
handoffs and interleaving, streamed and fresh sessions, and space-aware phrase
decoding. This checks the generated fixtures; it does not cover every gesture,
host app, or the full platform build.

## Shell replay

On an ARM64 Android guest with working ADB and ART, the same suites can run even
if the package manager is unavailable. From the LatinIME repo root, for one
ARM64 build (repeat for the reference and replacement):

```bash
set -e
build="$out/replacement"
guest=/data/local/tmp/latinime-replacement
unzip -p "$build/replay.apk" classes.dex > "$build/classes.dex"
unzip -p "$build/replay.apk" assets/main_en.dict > "$build/main_en.dict"
adb shell mkdir -p "$guest"
adb push "$build/classes.dex" "$build/main_en.dict" \
    "$build/libjni_latinimegoogle.so" "$guest/"
for mode in full adaptive continuation repeated long multiword context accents edges pointers corpus combined; do
    adb exec-out env "LD_LIBRARY_PATH=$guest" "CLASSPATH=$guest/classes.dex" \
        app_process64 /system/bin com.android.inputmethod.latin.Replay \
        "$guest/main_en.dict" "$mode" > "$build/$mode.json"
done
```

For 32-bit builds, use `app_process32` on a guest that supports the target ABI.
For x86 or x86-64, push `libjni_unbundled_latinimegoogle.so` instead.

Compare the captures as above. Shell replay exercises the same JNI calls as
instrumentation but does not check app installation.
