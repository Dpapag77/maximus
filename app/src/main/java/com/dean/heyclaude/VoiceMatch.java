package com.dean.heyclaude;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * "Teach my voice": a voiceprint is the average of the speaker vectors from your training
 * clips. A new wake word counts only if its vector is close enough to it.
 * Tested offline with 5 different voices: at the Normal setting (0.40) the trained voice got
 * through 40 of 41 times, other voices 4 of 164 times.
 */
final class VoiceMatch {
    static final float[] LEVELS = {0.35f, 0.40f, 0.45f};   // relaxed, normal, strict

    static float[] vector(String resultJson) {
        try {
            JSONArray a = new JSONObject(resultJson).optJSONArray("spk");
            if (a == null || a.length() == 0) return null;
            float[] v = new float[a.length()];
            for (int i = 0; i < v.length; i++) v[i] = (float) a.getDouble(i);
            return v;
        } catch (Exception e) { return null; }
    }

    static float cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) return 0;
        double d = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; }
        return na == 0 || nb == 0 ? 0 : (float) (d / Math.sqrt(na * nb));
    }

    static float[] average(List<float[]> vs) {
        float[] m = new float[vs.get(0).length];
        for (float[] v : vs) {
            double n = 0;
            for (float x : v) n += x * x;
            n = Math.sqrt(n);
            for (int i = 0; i < m.length; i++) m[i] += (float) (v[i] / n);
        }
        for (int i = 0; i < m.length; i++) m[i] /= vs.size();
        return m;
    }

    static boolean active(Context c) { return Prefs.voiceOnly(c) && Prefs.voiceprint(c) != null; }

    static float threshold(Context c) { return LEVELS[Math.max(0, Math.min(2, Prefs.voiceLevel(c)))]; }
}
