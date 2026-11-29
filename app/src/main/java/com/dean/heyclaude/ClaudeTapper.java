package com.dean.heyclaude;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Accessibility helper. Limited (in res/xml/tapper.xml) to the Claude app. It does nothing
 * on its own: it only acts when Hey Claude asks it to, right after the wake word, a test,
 * or a "teach" run. Its one job is to press Claude's voice mode button.
 */
public class ClaudeTapper extends AccessibilityService {
    static volatile ClaudeTapper instance;
    static volatile String lastResult = "";
    /** Buttons found on Claude's screen during a teach run, for the picker. */
    static volatile List<Target> candidates;

    private static final Pattern VOICE = Pattern.compile("voice", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_VOICE = Pattern.compile(
            "dictat|transcri|record|setting|choose|select|change voice|voice note|voice message"
                    + "|\\b(end|stop|exit|close|leave|hang up|mute|unmute|pause|send)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final long HUNT_MS = 10000, STEP_MS = 300;

    private final Handler main = new Handler(Looper.getMainLooper());
    private int mode;          // 0 idle, 1 start voice, 2 teach scan
    private long deadline;
    private int seen, clicks;
    private long clickedAt;
    private String pressed;
    private final Runnable step = this::step;

    // ---------- lifecycle ----------

    @Override protected void onServiceConnected() {
        instance = this;
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        try { registerReceiver(car, f, Context.RECEIVER_EXPORTED); } catch (Exception ignored) { }
        WakeService.pokeUi();
    }
    @Override public boolean onUnbind(Intent i) { cleanup(); WakeService.pokeUi(); return super.onUnbind(i); }
    @Override public void onDestroy() { cleanup(); super.onDestroy(); }

    private void cleanup() {
        instance = null;
        stop();
        try { unregisterReceiver(car); } catch (Exception ignored) { }
    }

    /** Car mode: start listening when the car's Bluetooth connects, stop when it drops. */
    private final BroadcastReceiver car = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (!Prefs.carMode(c)) return;
            @SuppressWarnings("deprecation") BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (d == null || !d.getAddress().equalsIgnoreCase(Prefs.carAddress(c))) return;
            if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(i.getAction())) {
                if (WakeService.running) return;
                // Android only lets an app start using the mic while it's on screen, so
                // flash a see-through screen for a moment to start listening.
                main.postDelayed(() -> {
                    try {
                        startActivity(new Intent(c, AutoStartActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
                    } catch (Exception ignored) { }
                }, 1500);
            } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(i.getAction())) {
                if (!WakeService.running) return;
                try { startService(new Intent(c, WakeService.class).setAction(WakeService.ACTION_CAR_GONE)); }
                catch (Exception ignored) { }
            }
        }
    };
    @Override public void onInterrupt() { }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        // Claude's screen changed while we're waiting for it: check sooner.
        if (mode != 0) { main.removeCallbacks(step); main.postDelayed(step, 150); }
    }

    static boolean on() { return instance != null; }

    /** True if the user switched the helper on in Settings (even if not bound yet). */
    static boolean enabled(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String me = new ComponentName(c, ClaudeTapper.class).flattenToString();
        String shortMe = new ComponentName(c, ClaudeTapper.class).flattenToShortString();
        return s != null && (s.contains(me) || s.contains(shortMe));
    }

    // ---------- public actions ----------

    /** Opens Claude and presses the voice mode button. */
    void startVoice(String method) {
        String err = Launcher.launch(this, method);
        if (err != null) { result("Couldn't open Claude: " + err); return; }
        begin(1);
    }

    /** Opens Claude, lists its buttons, then comes back so you can pick the voice one. */
    void teach(String method) {
        candidates = null;
        String err = Launcher.launch(this, method);
        if (err != null) { toast("Couldn't open Claude: " + err); return; }
        begin(2);
    }

    private void begin(int m) {
        mode = m;
        seen = 0; clicks = 0; clickedAt = 0; pressed = null;
        deadline = System.currentTimeMillis() + (m == 2 ? 6000 : HUNT_MS);
        main.removeCallbacks(step);
        main.postDelayed(step, 600);
    }

    private void stop() { mode = 0; main.removeCallbacks(step); }

    // ---------- the loop ----------

    private void step() {
        if (mode == 0) return;
        boolean late = System.currentTimeMillis() > deadline;
        AccessibilityNodeInfo root = claudeRoot();

        if (mode == 2) {
            List<Target> found = root == null ? new ArrayList<>() : scan(root);
            // Wait until the screen has settled a little and shows some buttons.
            if ((found.size() >= 2 && ++seen >= 3) || late) {
                stop();
                candidates = found;
                Intent back = new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(MainActivity.EXTRA_PICK, true);
                startActivity(back);
                return;
            }
            main.postDelayed(step, STEP_MS);
            return;
        }

        // mode 1: find and press the voice button.
        AccessibilityNodeInfo btn = root == null ? null : find(root);
        if (btn != null) {
            String label = labelOf(btn);
            if (clickedAt == 0) {
                // Seen twice in a row = the screen has finished drawing.
                if (++seen >= 2 && press(btn)) {
                    clicks++; clickedAt = System.currentTimeMillis(); pressed = label;
                }
            } else if (System.currentTimeMillis() - clickedAt > 1800) {
                // The same button is still there well after the press: try once more.
                boolean same = label == null ? pressed == null : label.equals(pressed);
                if (same && clicks < 2 && press(btn)) { clicks++; clickedAt = System.currentTimeMillis(); }
                else { done(true, pressed); return; }
            }
        } else if (clickedAt != 0) {
            // The button has gone, so voice mode opened.
            done(true, pressed);
            return;
        } else {
            seen = 0;
        }

        if (late) {
            if (clickedAt != 0) { done(true, null); return; }
            // Last resort for a taught button with no label: tap where it was.
            Target t = Target.decode(Prefs.target(this));
            if (root != null && t != null && t.label == null && t.relX > 0) {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                tap(t.relX * dm.widthPixels, t.relY * dm.heightPixels);
                done(true, null);
                return;
            }
            done(false, null);
            return;
        }
        main.postDelayed(step, STEP_MS);
    }

    private void done(boolean ok, String label) {
        stop();
        if (ok) result("Started voice mode" + (label != null ? " (pressed “" + label + "”)" : ""));
        else {
            result("Opened Claude but couldn't find the voice button. Open Maximus and use “Teach it”.");
            toast("Maximus: couldn't find the voice button. Use “Teach it” in the app.");
        }
    }

    private void result(String s) { lastResult = s; WakeService.pokeUi(); }

    // ---------- finding things ----------

    private AccessibilityNodeInfo claudeRoot() {
        try {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null && Launcher.CLAUDE.contentEquals(String.valueOf(r.getPackageName()))) return r;
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo wr = w.getRoot();
                if (wr != null && Launcher.CLAUDE.contentEquals(String.valueOf(wr.getPackageName()))) return wr;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private AccessibilityNodeInfo find(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collect(root, all, 0);
        Target t = Target.decode(Prefs.target(this));
        if (t != null) {
            if (t.viewId != null && t.label != null)
                for (AccessibilityNodeInfo n : all)
                    if (t.viewId.equals(n.getViewIdResourceName()) && t.label.equals(labelOf(n))) return n;
            if (t.label != null)
                for (AccessibilityNodeInfo n : all) if (t.label.equals(labelOf(n))) return n;
            if (t.viewId != null)
                for (AccessibilityNodeInfo n : all) if (t.viewId.equals(n.getViewIdResourceName())) return n;
        }
        // Best guess: a visible button whose label mentions voice.
        AccessibilityNodeInfo best = null;
        int bestScore = 0;
        for (AccessibilityNodeInfo n : all) {
            int s = guessScore(labelOf(n));
            if (s > bestScore && n.isVisibleToUser()) { best = n; bestScore = s; }
        }
        return best;
    }

    static int guessScore(String label) {
        if (label == null || !VOICE.matcher(label).find() || NOT_VOICE.matcher(label).find()) return 0;
        String l = label.toLowerCase();
        if (l.contains("voice mode")) return 3;
        if (l.contains("start voice") || l.contains("use voice") || l.equals("voice")) return 2;
        return 1;
    }

    private static void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 60) return;
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), out, depth + 1);
    }

    static String labelOf(AccessibilityNodeInfo n) {
        CharSequence d = n.getContentDescription();
        if (d != null && d.toString().trim().length() > 0) return d.toString().trim();
        CharSequence t = n.getText();
        if (t != null && t.toString().trim().length() > 0 && t.length() < 60) return t.toString().trim();
        return null;
    }

    /** Every pressable thing on Claude's screen, for the teach picker. */
    private List<Target> scan(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collect(root, all, 0);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float area = (float) dm.widthPixels * dm.heightPixels;
        List<Target> out = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (AccessibilityNodeInfo n : all) {
            if (!n.isClickable() || !n.isVisibleToUser()) continue;
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0 || r.width() * (float) r.height() > area * 0.25f) continue;
            String label = labelOf(n);
            if (label == null) label = childLabel(n, 0);
            Target t = new Target();
            t.label = label;
            t.viewId = n.getViewIdResourceName();
            t.relX = r.centerX() / (float) dm.widthPixels;
            t.relY = r.centerY() / (float) dm.heightPixels;
            String key = label + "@" + Math.round(t.relX * 20) + "," + Math.round(t.relY * 20);
            if (keys.contains(key)) continue;
            keys.add(key);
            out.add(t);
        }
        // Likely voice buttons first, then bottom of the screen (where the message box is).
        out.sort((a, b) -> {
            int s = Integer.compare(guessScore(b.label), guessScore(a.label));
            return s != 0 ? s : Float.compare(b.relY, a.relY);
        });
        return out.size() > 30 ? new ArrayList<>(out.subList(0, 30)) : out;
    }

    private static String childLabel(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 3) return null;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) continue;
            String l = labelOf(c);
            if (l != null) return l;
            l = childLabel(c, depth + 1);
            if (l != null) return l;
        }
        return null;
    }

    // ---------- pressing ----------

    private boolean press(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo c = n;
        int up = 0;
        while (c != null && !c.isClickable() && up++ < 4) c = c.getParent();
        if (c != null && c.isClickable() && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return tap(r.exactCenterX(), r.exactCenterY());
    }

    private boolean tap(float x, float y) {
        try {
            Path p = new Path();
            p.moveTo(x, y);
            GestureDescription g = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build();
            return dispatchGesture(g, null, null);
        } catch (Exception e) { return false; }
    }

    private void toast(String s) { main.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    // ---------- the remembered button ----------

    static final class Target {
        String label, viewId;
        float relX, relY;

        String encode() {
            return n(label) + "\u0001" + n(viewId) + "\u0001" + relX + "\u0001" + relY;
        }

        static Target decode(String s) {
            if (s == null || s.isEmpty()) return null;
            String[] a = s.split("\u0001", -1);
            if (a.length < 4) return null;
            Target t = new Target();
            t.label = a[0].isEmpty() ? null : a[0];
            t.viewId = a[1].isEmpty() ? null : a[1];
            try { t.relX = Float.parseFloat(a[2]); t.relY = Float.parseFloat(a[3]); } catch (Exception ignored) { }
            return t;
        }

        /** How it reads in the picker. */
        String describe() {
            String where = (relY > 0.66f ? "bottom" : relY < 0.33f ? "top" : "middle")
                    + (relX > 0.66f ? " right" : relX < 0.33f ? " left" : "");
            return (label != null ? "“" + label + "”" : "Button with no name") + "  ·  " + where
                    + (guessScore(label) > 0 ? "  ·  looks like voice mode" : "");
        }

        private static String n(String s) { return s == null ? "" : s; }
    }
}
