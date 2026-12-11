# LatinIME SLOP

Reverse engineered and reimplemented `libjni_latinimegoogle.so` for glide typing. This library is drop-in compatible with the stock lib.
Output of the reversed library is **IDENTICAL** for any set of inputs to its counterpart proprietary google library.

Google library hashes against which this one was tested:
```
armeabi-v7a	442a2a8bfcb25489564bc9433a916fa4dc0dba9000fe6f6f03f5939b985091e6
arm64-v8a	b1049983e6ac5cfc6d1c66e38959751044fad213dff0637a6cf1d2a2703e754f
x86	c882e12e6d48dd946e0b644c66868a720bd11ac3fecf152000e21a3d5abd59c9
x86_64	bd946d126c957b5a6dea3bafa07fa36a27950b30e2b684dffc60746d0a1c7ad8
```

`tests/jni-replay` contains test instrumentation to test the libraries on an emulator for known edge cases.

## Download
Releases available here: https://github.com/meganukebmp/LatinIME/releases/latest

If installing as a system library make sure to rename it to `libjni_latinimegoogle.so`
