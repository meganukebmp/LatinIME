// SPDX-License-Identifier: Apache-2.0
package com.android.inputmethod.latin;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import com.android.inputmethod.keyboard.ProximityInfo;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

public final class Replay extends Instrumentation {
    private static final String TAG = "LatinIMEReplay";
    private static final String KEYS = "qwertyuiopasdfghjklzxcvbnm";
    private static final int WIDTH = 1000, HEIGHT = 300, KEY_SIZE = 100, GRID_STRIDE = 16;
    private static final int RESULTS = 18, SLOT = 48, UNWRITTEN = -424242;
    private static final String WORD = "cat";
    private static final int ACCENT_LEFT = 850;
    private final int[] keyX = new int[KEYS.length()], keyY = new int[KEYS.length()];
    private boolean tapOnly;
    private boolean explicitOnly;
    private boolean adaptiveOnly;
    private boolean continuationOnly;
    private boolean repeatedOnly;
    private boolean longOnly;
    private boolean multiwordOnly;
    private boolean contextOnly;
    private boolean accentsOnly;
    private boolean edgesOnly;
    private boolean pointersOnly;
    private boolean corpusOnly;
    private boolean combinedOnly;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        setMode(args == null ? null : args.getString("mode"));
        start();
    }

    private void setMode(String mode) {
        tapOnly = "tap".equals(mode);
        explicitOnly = "explicit".equals(mode);
        adaptiveOnly = "adaptive".equals(mode);
        continuationOnly = "continuation".equals(mode);
        repeatedOnly = "repeated".equals(mode);
        longOnly = "long".equals(mode);
        multiwordOnly = "multiword".equals(mode);
        contextOnly = "context".equals(mode);
        accentsOnly = "accents".equals(mode);
        edgesOnly = "edges".equals(mode);
        pointersOnly = "pointers".equals(mode);
        corpusOnly = "corpus".equals(mode);
        combinedOnly = "combined".equals(mode);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected dictionary path and mode");
        Replay replay = new Replay();
        replay.setMode(args[1]);
        System.out.println(replay.runReplay(new File(args[0])).toString(2));
    }

    @Override public void onStart() {
        Bundle status = new Bundle();
        try {
            Context context = getTargetContext();
            File capture = new File(context.getFilesDir(), "capture.json");
            if (capture.exists() && !capture.delete()) throw new IllegalStateException("old capture");
            File dictFile = new File(context.getFilesDir(), "main_en.dict");
            try (InputStream input = context.getAssets().open("main_en.dict");
                 FileOutputStream output = new FileOutputStream(dictFile)) {
                byte[] buffer = new byte[16384];
                for (int n; (n = input.read(buffer)) != -1; ) output.write(buffer, 0, n);
            }
            JSONObject result = runReplay(dictFile);
            try (FileOutputStream stream = new FileOutputStream(capture)) {
                stream.write((result.toString(2) + "\n").getBytes(StandardCharsets.UTF_8));
            }
            status.putString("stream", "\nLatinIME replay complete: files/capture.json\n");
            finish(Activity.RESULT_OK, status);
        } catch (Exception | LinkageError failure) {
            Log.e(TAG, "JNI replay failed", failure);
            status.putString("stream", "\n" + Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, status);
        }
    }

    private static String processAbi() {
        return (Process.is64Bit() ? Build.SUPPORTED_64_BIT_ABIS : Build.SUPPORTED_32_BIT_ABIS)[0];
    }

    private JSONObject runReplay(File dictFile) throws Exception {
        System.loadLibrary(processAbi().startsWith("arm")
                ? "jni_latinimegoogle" : "jni_unbundled_latinimegoogle");
        Log.i(TAG, "library loaded and JNI_OnLoad completed");
        if (contextOnly) return replayContext();
        if (accentsOnly) return replayAccents();
        if (edgesOnly) return replayEdges();
        long dict = BinaryDictionary.openNative(dictFile.getPath(), 0, dictFile.length(), false);
        if (dict == 0) throw new IllegalStateException("openNative returned zero");
        try {
            int format = BinaryDictionary.getFormatVersionNative(dict);
            int probability = BinaryDictionary.getProbabilityNative(dict, WORD.codePoints().toArray());
            if (format != 202 || probability < 0) throw new IllegalStateException("dict or word lookup");
            Log.i(TAG, "opened format " + format + "; " + WORD + " probability=" + probability);
            JSONObject layout = new JSONObject();
            long proximity = makeKeyboard(layout);
            if (proximity == 0) throw new IllegalStateException("setProximityInfoNative returned zero");
            try {
                JSONArray runs = new JSONArray();
                long session = newSession(dictFile.length());
                try {
                    replay(runs, "tap", dict, proximity, session, 1, -1.0f, false, "", false);
                } finally {
                    DicTraverseSession.releaseDicTraverseSessionNative(session);
                }
                if (adaptiveOnly) {
                    for (int shift : new int[]{20, 35, 50, 65}) {
                        session = newSession(dictFile.length());
                        try {
                            replay(runs, "adaptive-" + shift, dict, proximity, session, 6, -1.0f,
                                    true, "", false, shift);
                        } finally {
                            DicTraverseSession.releaseDicTraverseSessionNative(session);
                        }
                    }
                } else if (continuationOnly) {
                    replayContinuation(runs, dict, proximity, dictFile.length());
                } else if (repeatedOnly) {
                    replayRepeated(runs, dict, proximity, dictFile.length());
                } else if (pointersOnly) {
                    replayPointers(runs, dict, proximity, dictFile.length());
                } else if (corpusOnly) {
                    replayCorpus(runs, dict, proximity, dictFile.length());
                } else if (combinedOnly) {
                    replayCombined(runs, dict, proximity, dictFile.length());
                } else if (longOnly) {
                    for (String word : new String[]{"keyboard", "typewriter"}) {
                        int[][] path = makePath(word, 6, 0);
                        int length = path[0].length;
                        session = newSession(dictFile.length());
                        try {
                            replayPath(runs, word + "-fresh-" + length, dict, proximity, session,
                                    1.0f, true, "", path, length, false);
                        } finally {
                            DicTraverseSession.releaseDicTraverseSessionNative(session);
                        }
                    }
                } else if (multiwordOnly) {
                    int[][] path = makePath("good morning", 6, 0);
                    for (int spaceAware : new int[]{0, 1}) {
                        session = newSession(dictFile.length());
                        try {
                            replayPath(runs, "good-morning-space-" + spaceAware, dict, proximity,
                                    session, 1.0f, true, "", path, path[0].length, false, spaceAware);
                        } finally {
                            DicTraverseSession.releaseDicTraverseSessionNative(session);
                        }
                    }
                    int[][] morning = makePath("morning", 6, 0);
                    for (String prev : new String[]{"", "good", "the"}) {
                        session = newSession(dictFile.length());
                        try {
                            replayPath(runs, "morning-context-" + (prev.isEmpty() ? "none" : prev),
                                    dict, proximity, session, 1.0f, true, prev, morning,
                                    morning[0].length, false);
                        } finally {
                            DicTraverseSession.releaseDicTraverseSessionNative(session);
                        }
                    }
                } else if (!tapOnly) {
                    replayGlides(runs, dict, proximity, dictFile.length());
                }
                return new JSONObject().put("fingerprint", Build.FINGERPRINT)
                        .put("abi", processAbi()).put("dictionary", "main_en.dict")
                        .put("dictionaryFormat", format).put("wordProbability", probability)
                        .put("unwritten", UNWRITTEN).put("layout", layout).put("runs", runs);
            } finally {
                ProximityInfo.releaseProximityInfoNative(proximity);
            }
        } finally {
            BinaryDictionary.closeNative(dict);
        }
    }

    private JSONObject replayContext() throws Exception {
        long dict = BinaryDictionary.createOnMemoryNative(403, "en", new String[0], new String[0]);
        if (dict == 0) throw new IllegalStateException("createOnMemoryNative returned zero");
        try {
            for (String word : new String[]{"cat", "car", "the", "my"}) {
                if (!BinaryDictionary.addUnigramEntryNative(dict, word.codePoints().toArray(),
                        120, null, 0, false, false, false, 0)) {
                    throw new IllegalStateException("add unigram: " + word);
                }
            }
            int[] cat = WORD.codePoints().toArray();
            int[][] the = {"the".codePoints().toArray()};
            boolean[] beginning = {false};
            if (!BinaryDictionary.addNgramEntryNative(dict, the, beginning, cat, 220, 0)) {
                throw new IllegalStateException("add bigram: the cat");
            }
            int format = BinaryDictionary.getFormatVersionNative(dict);
            int unigram = BinaryDictionary.getProbabilityNative(dict, cat);
            int bigram = BinaryDictionary.getNgramProbabilityNative(dict, the, beginning, cat);
            if (format != 403 || unigram != 120 || bigram != 220) {
                throw new IllegalStateException("context dictionary: " + format + ", " + unigram + ", " + bigram);
            }
            JSONObject layout = new JSONObject();
            long proximity = makeKeyboard(layout);
            if (proximity == 0) throw new IllegalStateException("setProximityInfoNative returned zero");
            JSONArray runs = new JSONArray();
            try {
                for (String prev : new String[]{"", "my", "the"}) {
                    long session = newSession(0);
                    try {
                        replay(runs, "context-" + (prev.isEmpty() ? "none" : prev),
                                dict, proximity, session, 6, 1.0f, true, prev, false);
                    } finally {
                        DicTraverseSession.releaseDicTraverseSessionNative(session);
                    }
                }
            } finally {
                ProximityInfo.releaseProximityInfoNative(proximity);
            }
            int noContext = contextCatScore(runs.getJSONObject(0));
            if (contextCatScore(runs.getJSONObject(1)) != noContext
                    || contextCatScore(runs.getJSONObject(2)) <= noContext) {
                throw new IllegalStateException("expected only 'the' to boost cat");
            }
            return new JSONObject().put("fingerprint", Build.FINGERPRINT)
                    .put("abi", processAbi()).put("dictionary", "context-fixture")
                    .put("dictionaryFormat", format).put("wordProbability", unigram)
                    .put("bigramProbability", bigram).put("unwritten", UNWRITTEN)
                    .put("layout", layout).put("runs", runs);
        } finally {
            BinaryDictionary.closeNative(dict);
        }
    }

    private static int contextCatScore(JSONObject run) throws Exception {
        JSONArray words = run.getJSONArray("words");
        for (int i = 0; i < words.length(); i++) {
            if (WORD.equals(words.getString(i)) && (run.getJSONArray("types").getInt(i) & 0xff) == 1) {
                return run.getJSONArray("scores").getInt(i);
            }
        }
        throw new IllegalStateException("expected dictionary cat in " + run.getString("case"));
    }

    private JSONObject replayAccents() throws Exception {
        long dict = BinaryDictionary.createOnMemoryNative(403, "fr", new String[0], new String[0]);
        if (dict == 0) throw new IllegalStateException("createOnMemoryNative returned zero");
        try {
            for (String word : new String[]{"cafe", "café", "cafes", "cafés"}) {
                if (!BinaryDictionary.addUnigramEntryNative(dict, word.codePoints().toArray(),
                        120, null, 0, false, false, false, 0)) {
                    throw new IllegalStateException("add unigram: " + word);
                }
            }
            JSONObject layouts = new JSONObject();
            JSONArray runs = new JSONArray();
            for (boolean accentedKey : new boolean[]{false, true}) {
                JSONObject layout = new JSONObject();
                String label = accentedKey ? "accent-key" : "base-key";
                long proximity = makeKeyboard(layout, accentedKey);
                if (proximity == 0) throw new IllegalStateException("setProximityInfoNative returned zero");
                layouts.put(label, layout);
                try {
                    for (String word : accentedKey
                            ? new String[]{"cafe", "café", "cafés"} : new String[]{"cafe"}) {
                        int[][] path = makePath(word, 6, 0);
                        long session = newSession(0);
                        try {
                            replayPath(runs, label + "-" + word, dict, proximity, session,
                                    1.0f, true, "", path, path[0].length, false);
                        } finally {
                            DicTraverseSession.releaseDicTraverseSessionNative(session);
                        }
                    }
                } finally {
                    ProximityInfo.releaseProximityInfoNative(proximity);
                }
            }
            return new JSONObject().put("fingerprint", Build.FINGERPRINT)
                    .put("abi", processAbi()).put("dictionary", "accent-fixture")
                    .put("dictionaryFormat", BinaryDictionary.getFormatVersionNative(dict))
                    .put("unwritten", UNWRITTEN).put("layout", layouts).put("runs", runs);
        } finally {
            BinaryDictionary.closeNative(dict);
        }
    }

    private JSONObject replayEdges() throws Exception {
        long dict = BinaryDictionary.createOnMemoryNative(403, "en", new String[0], new String[0]);
        if (dict == 0) throw new IllegalStateException("createOnMemoryNative returned zero");
        try {
            for (String word : new String[]{"cat", "car", "can", "caþt", "catþ"}) {
                if (!BinaryDictionary.addUnigramEntryNative(dict, word.codePoints().toArray(),
                        120, null, 0, false, false, false, 0)) {
                    throw new IllegalStateException("add unigram: " + word);
                }
            }
            JSONObject layout = new JSONObject();
            long proximity = makeKeyboard(layout);
            if (proximity == 0) throw new IllegalStateException("setProximityInfoNative returned zero");
            JSONArray runs = new JSONArray();
            try {
                for (String name : new String[]{"clean", "noisy", "outside", "incomplete", "no-match"}) {
                    int[][] path = makePath(WORD, 6, 0);
                    int size = path[0].length;
                    if (name.equals("noisy")) {
                        for (int i = 1; i < size - 1; i++) path[1][i] += i % 2 == 0 ? 37 : -37;
                    } else if (name.equals("outside")) {
                        path[0][size - 1] = -40;
                        path[1][size - 1] = HEIGHT + 40;
                    } else if (name.equals("incomplete")) {
                        size = 8;
                    } else if (name.equals("no-match")) {
                        path[0][0] = -400;
                        path[1][0] = HEIGHT + 400;
                        size = 1;
                    }
                    long session = newSession(0);
                    try {
                        replayPath(runs, "edge-" + name, dict, proximity, session,
                                1.0f, true, "", path, size, name.equals("clean"));
                    } finally {
                        DicTraverseSession.releaseDicTraverseSessionNative(session);
                    }
                }
            } finally {
                ProximityInfo.releaseProximityInfoNative(proximity);
            }
            return new JSONObject().put("fingerprint", Build.FINGERPRINT)
                    .put("abi", processAbi()).put("dictionary", "edge-fixture")
                    .put("dictionaryFormat", BinaryDictionary.getFormatVersionNative(dict))
                    .put("unwritten", UNWRITTEN).put("layout", layout).put("runs", runs);
        } finally {
            BinaryDictionary.closeNative(dict);
        }
    }

    private void replayPointers(JSONArray runs, long dict, long proximity, long dictSize)
            throws Exception {
        for (String name : new String[]{"single", "split", "split-auto", "alternating", "second-only"}) {
            int[][] path = Arrays.copyOf(makePath(WORD, 6, 0), 4);
            int size = path[0].length;
            path[3] = new int[size];
            for (int i = 0; i < size; i++) {
                if (name.startsWith("split")) path[3][i] = i < 7 ? 0 : 1;
                else if (name.equals("alternating")) path[3][i] = i % 2;
                else if (name.equals("second-only")) path[3][i] = 1;
            }
            long session = newSession(dictSize);
            try {
                replayPath(runs, "pointers-" + name, dict, proximity, session,
                        name.equals("split-auto") ? -1.0f : 1.0f, true, "", path, size, false);
            } finally {
                DicTraverseSession.releaseDicTraverseSessionNative(session);
            }
        }
    }

    private void replayCorpus(JSONArray runs, long dict, long proximity, long dictSize)
            throws Exception {
        for (String word : new String[]{"at", "go", "quiz", "jump", "glide", "hello", "coffee",
                "letter", "pizza", "quick", "sphinx", "rhythm", "tomorrow", "wonderful",
                "computer", "international"}) {
            for (String shape : new String[]{"center", "sparse", "curved"}) {
                int steps = shape.equals("sparse") ? 2 : 6;
                int[][] path = makePath(word, steps, 0);
                for (int i = 0; i < path[0].length; i++) {
                    if (shape.equals("sparse")) path[2][i] = i * 95;
                    if (shape.equals("curved")) {
                        int bend = (i / steps % 2 == 0 ? 1 : -1) * (i % steps) * (steps - i % steps);
                        path[0][i] += 3 * bend + 13;
                        path[1][i] += 4 * bend - 9;
                        path[2][i] = 18 * i + 11 * (i / steps);
                    }
                }
                replayFresh(runs, "corpus-" + word + "-" + shape, dict, proximity, dictSize, path,
                        path[0].length, shape.equals("center") ? 1.0f : -1.0f, 0);
            }
        }
    }

    private void replayCombined(JSONArray runs, long dict, long proximity, long dictSize)
            throws Exception {
        for (String phrase : new String[]{"quoted", "good morning", "see you", "thank you",
                "have a nice day"}) {
            String label = "combined-" + phrase.replace(' ', '-');
            int[][] path = Arrays.copyOf(makePath(phrase, 6, 0), 4);
            int full = path[0].length;
            int spaceAware = phrase.indexOf(' ') >= 0 ? 1 : 0;
            replayFresh(runs, label + "-single", dict, proximity, dictSize, path, full, 1.0f, spaceAware);
            for (String split : new String[]{"interleaved", "handoff"}) {
                path[3] = new int[full];
                int handoff = phrase.indexOf(' ') >= 0 ? phrase.indexOf(' ') * 6 : full / 2;
                for (int i = 0; i < full; i++) {
                    path[3][i] = split.equals("interleaved") ? i % 2 : i < handoff ? 0 : 1;
                }
                String name = label + "-" + split;
                float weight = split.equals("interleaved") ? 1.0f : -1.0f;
                if (spaceAware != 0) {
                    replayFresh(runs, name + "-space-off", dict, proximity, dictSize, path, full, weight, 0);
                }
                int[] lengths = {full / 3, 2 * full / 3, full};
                long session = newSession(dictSize);
                try {
                    for (int size : lengths) {
                        replayPath(runs, name + "-stream-" + size, dict, proximity, session,
                                weight, true, "", path, size, false, spaceAware);
                    }
                    ++path[2][0];
                    replayPath(runs, name + "-edited", dict, proximity, session,
                            weight, true, "", path, full, false, spaceAware);
                } finally {
                    DicTraverseSession.releaseDicTraverseSessionNative(session);
                }
                replayFresh(runs, name + "-fresh-edited", dict, proximity, dictSize,
                        path, full, weight, spaceAware);
                --path[2][0];
                for (int size : lengths) {
                    replayFresh(runs, name + "-fresh-" + size, dict, proximity, dictSize,
                            path, size, weight, spaceAware);
                }
            }
        }
    }

    private void replayFresh(JSONArray runs, String name, long dict, long proximity, long dictSize,
            int[][] path, int size, float weight, int spaceAware) throws Exception {
        long session = newSession(dictSize);
        try {
            replayPath(runs, name, dict, proximity, session, weight, true, "", path, size,
                    false, spaceAware);
        } finally {
            DicTraverseSession.releaseDicTraverseSessionNative(session);
        }
    }

    private void replayRepeated(JSONArray runs, long dict, long proximity, long dictSize)
            throws Exception {
        int steps = 6;
        int atT = 2 * steps;
        for (String variant : new String[]{"straight", "dwell", "loop"}) {
            int[][] path = makePath("later", steps, 0);
            if (variant.equals("dwell")) {
                for (int i = atT; i < path[2].length; i++) path[2][i] += i == atT ? 400 : 800;
            } else if (variant.equals("loop")) {
                int[] dx = {26, 36, 26, 0, -26, -36, -26, 0};
                int[] dy = {11, 36, 61, 72, 61, 36, 11, 0};
                int[][] extended = new int[3][path[0].length + dx.length];
                for (int i = 0; i < 2; i++) {
                    System.arraycopy(path[i], 0, extended[i], 0, atT + 1);
                    System.arraycopy(path[i], atT + 1, extended[i], atT + 1 + dx.length,
                            path[i].length - atT - 1);
                }
                for (int i = 0; i < dx.length; i++) {
                    extended[0][atT + 1 + i] = path[0][atT] + dx[i];
                    extended[1][atT + 1 + i] = path[1][atT] + dy[i];
                }
                for (int i = 0; i < extended[2].length; i++) extended[2][i] = i * 30;
                path = extended;
            }
            long session = newSession(dictSize);
            try {
                replayPath(runs, "repeat-" + variant, dict, proximity, session,
                        1.0f, true, "", path, path[0].length, false);
            } finally {
                DicTraverseSession.releaseDicTraverseSessionNative(session);
            }
        }
    }

    private void replayContinuation(JSONArray runs, long dict, long proximity, long dictSize)
            throws Exception {
        int[][] path = makePath("quoted", 6, 0);
        int full = path[0].length;
        int[] lengths = {full - 18, full - 12, full - 6, full};
        long session = newSession(dictSize);
        try {
            for (int length : lengths) {
                replayPath(runs, "quoted-stream-" + length, dict, proximity, session,
                        1.0f, true, "", path, length, false);
            }
            ++path[2][0];
            replayPath(runs, "quoted-edited", dict, proximity, session,
                    1.0f, true, "", path, full, false);
        } finally {
            DicTraverseSession.releaseDicTraverseSessionNative(session);
        }
        session = newSession(dictSize);
        try {
            replayPath(runs, "quoted-fresh-edited", dict, proximity, session,
                    1.0f, true, "", path, full, false);
        } finally {
            DicTraverseSession.releaseDicTraverseSessionNative(session);
        }
        --path[2][0];
        for (int length : lengths) {
            session = newSession(dictSize);
            try {
                replayPath(runs, "quoted-fresh-" + length, dict, proximity, session,
                        1.0f, true, "", path, length, false);
            } finally {
                DicTraverseSession.releaseDicTraverseSessionNative(session);
            }
        }
    }

    private void replayGlides(JSONArray runs, long dict, long proximity, long dictSize) throws Exception {
        for (float weight : explicitOnly ? new float[]{0.25f, 1.0f} : new float[]{-1.0f, 0.25f, 1.0f}) {
            long session = newSession(dictSize);
            try {
                replay(runs, "glide", dict, proximity, session, 6, weight, true, "", false);
            } finally {
                DicTraverseSession.releaseDicTraverseSessionNative(session);
            }
        }
        if (explicitOnly) return;
        long session = newSession(dictSize);
        try {
            replay(runs, "glide-prefix", dict, proximity, session, 6, -1.0f, true, "", true);
            replay(runs, "glide-append", dict, proximity, session, 6, -1.0f, true, "", false);
        } finally {
            DicTraverseSession.releaseDicTraverseSessionNative(session);
        }
        session = newSession(dictSize);
        try {
            replay(runs, "glide-context", dict, proximity, session, 6, -1.0f, true, "the", false);
        } finally {
            DicTraverseSession.releaseDicTraverseSessionNative(session);
        }
    }

    private static long newSession(long size) {
        long session = DicTraverseSession.setDicTraverseSessionNative("en", size);
        if (session == 0) throw new IllegalStateException("setDicTraverseSessionNative returned zero");
        return session;
    }

    private long makeKeyboard(JSONObject layout) throws Exception {
        return makeKeyboard(layout, false);
    }

    private long makeKeyboard(JSONObject layout, boolean accentedKey) throws Exception {
        boolean hasSpacebar = multiwordOnly || combinedOnly;
        int[] codes = (hasSpacebar ? KEYS + " " : accentedKey ? KEYS + "é" : KEYS)
                .codePoints().toArray();
        int[] widths = new int[codes.length], heights = new int[codes.length];
        Arrays.fill(widths, KEY_SIZE);
        Arrays.fill(heights, KEY_SIZE);
        for (int i = 0; i < KEYS.length(); i++) {
            keyX[i] = i < 10 ? i * 100 : i < 19 ? (i - 10) * 100 + 50 : (i - 19) * 100 + 150;
            keyY[i] = i < 10 ? 0 : i < 19 ? 100 : 200;
        }
        int[] layoutX = keyX, layoutY = keyY;
        int height = HEIGHT;
        if (hasSpacebar) {
            layoutX = Arrays.copyOf(keyX, codes.length);
            layoutY = Arrays.copyOf(keyY, codes.length);
            layoutX[KEYS.length()] = 250;
            layoutY[KEYS.length()] = HEIGHT;
            widths[KEYS.length()] = 500;
            height += KEY_SIZE;
        } else if (accentedKey) {
            layoutX = Arrays.copyOf(keyX, codes.length);
            layoutY = Arrays.copyOf(keyY, codes.length);
            layoutX[KEYS.length()] = ACCENT_LEFT;
            layoutY[KEYS.length()] = HEIGHT - KEY_SIZE;
        }
        int cols = WIDTH / KEY_SIZE, rows = height / KEY_SIZE;
        int[] grid = new int[cols * rows * GRID_STRIDE];
        Arrays.fill(grid, -1);
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int start = (row * cols + col) * GRID_STRIDE;
                Integer[] order = new Integer[codes.length];
                int[] distance = new int[codes.length];
                for (int i = 0; i < codes.length; i++) {
                    order[i] = i;
                    int dx = col * KEY_SIZE - layoutX[i], dy = row * KEY_SIZE - layoutY[i];
                    distance[i] = dx * dx + dy * dy;
                }
                Arrays.sort(order, (a, b) -> Integer.compare(distance[a], distance[b]));
                for (int i = 0; i < GRID_STRIDE && distance[order[i]] <= 150 * 150; i++) {
                    grid[start + i] = codes[order[i]];
                }
            }
        }
        layout.put("width", WIDTH).put("height", height).put("gridWidth", cols).put("gridHeight", rows)
                .put("keySize", KEY_SIZE).put("keyX", new JSONArray(layoutX)).put("keyY", new JSONArray(layoutY))
                .put("codes", new JSONArray(codes)).put("grid", new JSONArray(grid)).put("calibrated", false);
        if (hasSpacebar) layout.put("keyWidths", new JSONArray(widths));
        return ProximityInfo.setProximityInfoNative(WIDTH, height, cols, rows, KEY_SIZE, KEY_SIZE, grid,
                codes.length, layoutX, layoutY, widths, heights, codes, null, null, null);
    }

    private void replay(JSONArray runs, String name, long dict, long proximity, long session,
            int steps, float requestedWeight, boolean gesture, String prev, boolean prefix) throws Exception {
        replay(runs, name, dict, proximity, session, steps, requestedWeight, gesture, prev, prefix, 0);
    }

    private void replay(JSONArray runs, String name, long dict, long proximity, long session,
            int steps, float requestedWeight, boolean gesture, String prev, boolean prefix, int shift) throws Exception {
        int[][] path = makePath(WORD, steps, shift);
        replayPath(runs, name, dict, proximity, session, requestedWeight, gesture, prev, path,
                path[0].length - (prefix ? 2 : 0), !prefix && shift == 0);
    }

    private int[][] makePath(String word, int steps, int shift) {
        int size = 1 + (word.length() - 1) * steps;
        int[] x = new int[size], y = new int[size], t = new int[size];
        for (int i = 0; i < size; i++) {
            int segment = Math.min(i / steps, word.length() - 2);
            char fromCode = word.charAt(segment), toCode = word.charAt(segment + 1);
            int from = KEYS.indexOf(fromCode), to = KEYS.indexOf(toCode);
            int step = i - segment * steps;
            int fromX = fromCode == 'é' ? ACCENT_LEFT + KEY_SIZE / 2
                    : from < 0 ? WIDTH / 2 : keyX[from] + KEY_SIZE / 2;
            int fromY = (fromCode == 'é' ? HEIGHT - KEY_SIZE : from < 0 ? HEIGHT : keyY[from]) + KEY_SIZE / 2;
            int toX = toCode == 'é' ? ACCENT_LEFT + KEY_SIZE / 2
                    : to < 0 ? WIDTH / 2 : keyX[to] + KEY_SIZE / 2;
            int toY = (toCode == 'é' ? HEIGHT - KEY_SIZE : to < 0 ? HEIGHT : keyY[to]) + KEY_SIZE / 2;
            x[i] = fromX + (toX - fromX) * step / steps + shift;
            y[i] = fromY + (toY - fromY) * step / steps + shift / 2;
            t[i] = i * 30;
        }
        return new int[][]{x, y, t};
    }

    private void replayPath(JSONArray runs, String name, long dict, long proximity, long session,
            float requestedWeight, boolean gesture, String prev, int[][] path, int size,
            boolean expectCat) throws Exception {
        replayPath(runs, name, dict, proximity, session, requestedWeight, gesture, prev, path,
                size, expectCat, 0);
    }

    private void replayPath(JSONArray runs, String name, long dict, long proximity, long session,
            float requestedWeight, boolean gesture, String prev, int[][] path, int size,
            boolean expectCat, int spaceAware) throws Exception {
        int[] x = Arrays.copyOf(path[0], size), y = Arrays.copyOf(path[1], size);
        int[] t = Arrays.copyOf(path[2], size);
        int[] ids = path.length == 4 && path[3] != null ? Arrays.copyOf(path[3], size) : new int[size];
        int[] in = new int[SLOT];
        Arrays.fill(in, -1);
        if (!gesture) for (int i = 0; i < WORD.length(); i++) in[i] = WORD.charAt(i);
        int[] options = {gesture ? 1 : 0, gesture ? 0 : 1, 0, spaceAware, 1000};
        int[][] previous = prev.isEmpty() ? new int[0][] : new int[][]{prev.codePoints().toArray()};
        int[] count = output(1), cp = output(SLOT * RESULTS), score = output(RESULTS);
        int[] space = output(RESULTS), flags = output(RESULTS), confidence = output(1);
        float[] weight = {requestedWeight};
        BinaryDictionary.getSuggestionsNative(dict, proximity, session, x, y, t, ids, in, size, options,
                previous, new boolean[previous.length], previous.length, count, cp, score, space, flags,
                confidence, weight);
        boolean expectEmpty = name.equals("edge-no-match") || name.equals("pointers-second-only");
        int minimum = corpusOnly || combinedOnly ? 0 : 1;
        if (expectEmpty ? count[0] != 0 : count[0] < minimum || count[0] > RESULTS) {
            throw new IllegalStateException(name + ": count=" + count[0]);
        }
        JSONArray words = new JSONArray();
        boolean foundWord = false;
        for (int row = 0; row < count[0]; row++) {
            int start = row * SLOT, length = 0;
            while (length < SLOT && cp[start + length] != 0) length++;
            String word = new String(cp, start, length);
            foundWord |= WORD.equals(word);
            words.put(word);
        }
        if (expectCat && !foundWord) throw new IllegalStateException(name + ": expected " + WORD + " in " + words);
        Log.i(TAG, name + ": " + count[0] + " results"
                + (count[0] == 0 ? "" : "; last=" + words.getString(count[0] - 1)));
        runs.put(new JSONObject().put("case", name).put("requestedWeight", requestedWeight)
                .put("x", new JSONArray(x)).put("y", new JSONArray(y)).put("times", new JSONArray(t))
                .put("pointerIds", new JSONArray(ids)).put("inputCodePoints", new JSONArray(in))
                .put("options", new JSONArray(options)).put("previousWord", prev).put("words", words)
                .put("count", new JSONArray(count)).put("codePoints", new JSONArray(cp))
                .put("scores", new JSONArray(score)).put("spaceIndices", new JSONArray(space))
                .put("types", new JSONArray(flags)).put("confidence", new JSONArray(confidence))
                .put("returnedWeight", weight[0]));
    }

    private static int[] output(int size) {
        int[] value = new int[size];
        Arrays.fill(value, UNWRITTEN);
        return value;
    }
}
