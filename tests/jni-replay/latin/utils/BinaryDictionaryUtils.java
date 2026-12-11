// SPDX-License-Identifier: Apache-2.0
package com.android.inputmethod.latin.utils;

final class BinaryDictionaryUtils {
    static native boolean createEmptyDictFileNative(String path, long version, String locale,
            String[] keys, String[] values);
    static native float calcNormalizedScoreNative(int[] before, int[] after, int score);
    static native int setCurrentTimeForTestNative(int seconds);
}
