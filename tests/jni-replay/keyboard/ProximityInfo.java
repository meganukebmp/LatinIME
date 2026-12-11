// SPDX-License-Identifier: Apache-2.0
package com.android.inputmethod.keyboard;

public final class ProximityInfo {
    public static native long setProximityInfoNative(int width, int height, int gridWidth,
            int gridHeight, int keyWidth, int keyHeight, int[] grid, int count, int[] x, int[] y,
            int[] widths, int[] heights, int[] codes, float[] sweetX, float[] sweetY, float[] radii);
    public static native void releaseProximityInfoNative(long proximity);
}
