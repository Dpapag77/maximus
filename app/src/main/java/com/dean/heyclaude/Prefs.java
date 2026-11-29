package com.dean.heyclaude;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("hey", Context.MODE_PRIVATE);
    }
    static String method(Context c) { return p(c).getString("method", Launcher.M_APP); }
    static void method(Context c, String v) { p(c).edit().putString("method", v).apply(); }
    static int cooldown(Context c) { return p(c).getInt("cooldown", 60); }
    static void cooldown(Context c, int v) { p(c).edit().putInt("cooldown", v).apply(); }
    static boolean beep(Context c) { return p(c).getBoolean("beep", true); }
    static void beep(Context c, boolean v) { p(c).edit().putBoolean("beep", v).apply(); }
    static String shortcut(Context c) { return p(c).getString("shortcut", ""); }
    static void shortcut(Context c, String v) { p(c).edit().putString("shortcut", v).apply(); }
    /** Start voice mode automatically (needs the accessibility helper). */
    static boolean autoVoice(Context c) { return p(c).getBoolean("autoVoice", true); }
    static void autoVoice(Context c, boolean v) { p(c).edit().putBoolean("autoVoice", v).apply(); }
    /** The button you taught it, encoded by ClaudeTapper.Target. Empty = use its best guess. */
    static String target(Context c) { return p(c).getString("target", ""); }
    static void target(Context c, String v) { p(c).edit().putString("target", v).apply(); }
    /** Wake phrase, lower case. "hey claude" also accepts "hi claude" / "okay claude". */
    static String phrase(Context c) { return p(c).getString("phrase", "hey claude"); }
    static void phrase(Context c, String v) { p(c).edit().putString("phrase", v).apply(); }
    /** Chime and listen again as soon as the voice chat ends. */
    static boolean chime(Context c) { return p(c).getBoolean("chime", true); }
    static void chime(Context c, boolean v) { p(c).edit().putBoolean("chime", v).apply(); }
    /** Car mode: start listening when the car's Bluetooth connects, stop when it disconnects. */
    static boolean carMode(Context c) { return p(c).getBoolean("carMode", false); }
    static void carMode(Context c, boolean v) { p(c).edit().putBoolean("carMode", v).apply(); }
    static String carAddress(Context c) { return p(c).getString("carAddress", ""); }
    static String carName(Context c) { return p(c).getString("carName", ""); }
    /** Listen for a phone command after the wake word (otherwise go straight to Claude). */
    static boolean commands(Context c) { return p(c).getBoolean("commands", true); }
    static void commands(Context c, boolean v) { p(c).edit().putBoolean("commands", v).apply(); }
    /** Read incoming texts out loud while listening. */
    static boolean readTexts(Context c) { return p(c).getBoolean("readTexts", true); }
    static void readTexts(Context c, boolean v) { p(c).edit().putBoolean("readTexts", v).apply(); }
    static String myName(Context c) { return p(c).getString("myName", ""); }
    static void myName(Context c, String v) { p(c).edit().putString("myName", v).apply(); }
    /** Emergency contacts as [name, number]. */
    static java.util.List<String[]> emergency(Context c) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        for (String e : p(c).getString("emergency", "").split("\u0002")) {
            String[] a = e.split("\u0001", -1);
            if (a.length == 2 && !a[1].isEmpty()) out.add(a);
        }
        return out;
    }
    static void emergency(Context c, java.util.List<String[]> list) {
        StringBuilder b = new StringBuilder();
        for (String[] e : list) { if (b.length() > 0) b.append('\u0002'); b.append(e[0]).append('\u0001').append(e[1]); }
        p(c).edit().putString("emergency", b.toString()).apply();
    }
    /** Where the car was when it last disconnected: "lat,lng,timeMillis". */
    static String parked(Context c) { return p(c).getString("parked", ""); }
    static void parked(Context c, String v) { p(c).edit().putString("parked", v).apply(); }
    static void car(Context c, String address, String name) {
        p(c).edit().putString("carAddress", address).putString("carName", name).apply();
    }
}
