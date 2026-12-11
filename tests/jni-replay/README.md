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

To compare against a reference Android x86-64 library, build a second APK using
the same signing key. The reference is supplied locally:

```bash
bash tests/jni-replay/build.sh "$out/reference" /path/to/reference.so
```

## Run and compare

Use the same Android x86-64 API 28 device or emulator for both APKs. With the
reference and replacement APKs built as above:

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
decoding. This verifies parity on the generated fixtures, not on all gestures or
host apps. ARM64 runtime and full platform builds are not covered by this check.
