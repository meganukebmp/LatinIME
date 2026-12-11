// SPDX-License-Identifier: Apache-2.0
package com.android.inputmethod.latin;

final class DicTraverseSession {
    static native long setDicTraverseSessionNative(String locale, long dictSize);
    static native void initDicTraverseSessionNative(long session, long dict, int[] previous, int length);
    static native void releaseDicTraverseSessionNative(long session);
}
