// SPDX-License-Identifier: Apache-2.0
package com.android.inputmethod.latin;

import com.android.inputmethod.latin.utils.WordInputEventForPersonalization;
import java.util.ArrayList;

final class BinaryDictionary {
    static native long openNative(String path, long offset, long size, boolean updatable);
    static native long createOnMemoryNative(long version, String locale, String[] keys, String[] values);
    static native void closeNative(long dict);
    static native int getFormatVersionNative(long dict);
    static native void getHeaderInfoNative(long dict, int[] size, int[] version,
            ArrayList<int[]> keys, ArrayList<int[]> values);
    static native boolean flushNative(long dict, String path);
    static native boolean needsToRunGCNative(long dict, boolean mindsBlockByGC);
    static native boolean flushWithGCNative(long dict, String path);
    static native void getSuggestionsNative(long dict, long proximity, long session,
            int[] x, int[] y, int[] times, int[] pointers, int[] inputCodePoints, int size,
            int[] options, int[][] previous, boolean[] beginning, int previousCount, int[] count,
            int[] codePoints, int[] scores, int[] spaces, int[] types, int[] confidence, float[] weight);
    static native int getProbabilityNative(long dict, int[] word);
    static native int getMaxProbabilityOfExactMatchesNative(long dict, int[] word);
    static native int getNgramProbabilityNative(long dict, int[][] previous, boolean[] beginning,
            int[] word);
    static native void getWordPropertyNative(long dict, int[] word, boolean bos, int[] outWord,
            boolean[] flags, int[] probability, ArrayList<?> a, ArrayList<?> b, ArrayList<?> c,
            ArrayList<?> d, ArrayList<?> e, ArrayList<?> f);
    static native int getNextWordNative(long dict, int token, int[] word, boolean[] flags);
    static native boolean addUnigramEntryNative(long dict, int[] word, int probability, int[] shortcut,
            int shortcutProbability, boolean bos, boolean notAWord, boolean offensive, int timestamp);
    static native boolean removeUnigramEntryNative(long dict, int[] word);
    static native boolean addNgramEntryNative(long dict, int[][] previous, boolean[] beginning,
            int[] word, int probability, int timestamp);
    static native boolean removeNgramEntryNative(long dict, int[][] previous, boolean[] beginning,
            int[] word);
    static native boolean updateEntriesForWordWithNgramContextNative(long dict, int[][] previous,
            boolean[] beginning, int[] word, boolean valid, int count, int timestamp);
    static native int updateEntriesForInputEventsNative(long dict,
            WordInputEventForPersonalization[] events, int start);
    static native String getPropertyNative(long dict, String query);
    static native boolean isCorruptedNative(long dict);
    static native boolean migrateNative(long dict, String path, long version);
}
