package com.dean.heyclaude;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.AssetManager;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioAttributes;
import android.media.AudioRecordingConfiguration;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.regex.Pattern;

/** Listens on the phone itself (offline) for "Hey Claude", then brings Claude up. */
public class WakeService extends Service implements RecognitionListener {
    static final String ACTION_STOP = "com.dean.heyclaude.STOP";
    static final String ACTION_RESUME = "com.dean.heyclaude.RESUME";
    static final String ACTION_RELOAD = "com.dean.heyclaude.RELOAD";
    /** Car disconnected: save where you parked, then stop. */
    static final String ACTION_CAR_GONE = "com.dean.heyclaude.CAR_GONE";
    static volatile WakeService instance;
    private boolean busy;   // in the middle of a command or reading a text
    private static final String CH_RUN = "run";
    private static final String CH_ALERT = "alert";
    private static final int NOTIF_RUN = 1;
    private static final int NOTIF_TAP = 2;
    private static final String MODEL_VERSION = "small-en-us-0.15";

    static final String DEFAULT_PHRASE = "hey claude";
    /** What counts as the wake word right now (set when listening starts). */
    private Pattern fire = Pattern.compile("\\b(hey|hi|okay|they) claude\\b");

    /** Wake phrases the recognizer is allowed to produce for this wake word. */
    static String[] phrasesFor(String phrase) {
        if (DEFAULT_PHRASE.equals(phrase)) return new String[]{"hey claude", "hi claude", "okay claude"};
        return new String[]{phrase};
    }

    /** Finished sentences matching this fire the wake-up. For the default, "they claude"
     *  is how the offline model sometimes hears a quick "hey Claude". */
    static Pattern fireFor(String phrase) {
        if (DEFAULT_PHRASE.equals(phrase)) return Pattern.compile("\\b(hey|hi|okay|they) claude\\b");
        return Pattern.compile("\\b" + Pattern.quote(phrase) + "\\b");
    }

    interface Listener { void onUpdate(); }
    static volatile Listener listener;
    static volatile boolean running;
    static volatile String status = "Off";
    static volatile String lastHeard = "";
    static volatile int triggers;
    /** Voice match score of the last wake word heard (-1 = not checked). */
    static volatile float lastScore = -1;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private Model model;
    private org.vosk.SpeakerModel spkModel;
    private Pattern learned;   // how the recognizer hears YOU say the wake word (from training)
    private SpeechService speech;
    private boolean paused;
    private long resumeAt;
    private View overlay;

    private final Runnable resumeTask = this::resume;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!paused) return;
            long left = Math.max(0, (resumeAt - System.currentTimeMillis()) / 1000);
            setStatus("Paused, listening again in " + left + "s");
            main.postDelayed(this, 1000);
        }
    };

    /** Lets other parts (the voice button helper) refresh the app screen. */
    static void pokeUi() {
        Listener l = listener;
        if (l != null) main.post(l::onUpdate);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) { stopSelf(); return START_NOT_STICKY; }
        if (ACTION_CAR_GONE.equals(action)) {
            if (!running) { stopSelf(); return START_NOT_STICKY; }
            stopListening();
            paused = true;
            setStatus("Car disconnected: saving where you parked…");
            new Assistant(this, model, () -> { }, o -> { }).saveParking(this::stopSelf);
            return START_NOT_STICKY;
        }
        if (ACTION_RESUME.equals(action) && running) { resume(); return START_STICKY; }
        if (ACTION_RELOAD.equals(action) && running) {
            // Wake word changed: restart the recognizer with the new one.
            if (!paused) { stopListening(); startListening(); }
            return START_STICKY;
        }
        if (!running) {
            channels();
            try {
                int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                // With location allowed, the emergency text and parking spot can include where you are.
                if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                    types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
                startForeground(NOTIF_RUN, runNotification("Starting up…", false), types);
            } catch (Exception e) {
                // Android won't let a mic service start from the background (e.g. after
                // the system killed it); it has to be started from the app screen.
                setStatus("Off. Open the app and tap Start");
                stopSelf();
                return START_NOT_STICKY;
            }
            running = true;
            instance = this;
        }
        if (model == null) loadModel(); else if (!paused) startListening();
        return START_STICKY;
    }

    // ---------- model + mic ----------

    private void loadModel() {
        setStatus("Loading voice model…");
        new Thread(() -> {
            try {
                File dir = Models.ensure(this, Models.SPEECH, Models.SPEECH_VERSION);
                Model m = new Model(dir.getAbsolutePath());
                org.vosk.SpeakerModel sm = null;
                try { sm = new org.vosk.SpeakerModel(Models.ensure(this, Models.SPEAKER, Models.SPEAKER_VERSION).getAbsolutePath()); }
                catch (Throwable ignored) { }
                org.vosk.SpeakerModel spk = sm;
                main.post(() -> {
                    if (!running) { m.close(); if (spk != null) spk.close(); return; }
                    model = m;
                    spkModel = spk;
                    startListening();
                });
            } catch (Throwable t) {
                main.post(() -> setStatus("Voice model failed: " + t.getMessage()));
            }
        }, "model-load").start();
    }

    private void startListening() {
        if (speech != null || model == null || !running) return;
        try {
            // Wake phrases plus a few hundred everyday words. The everyday words soak up
            // normal talk ("hey, cloudy today", "okay cool") so it isn't forced into a
            // wake phrase, which is what causes false wake-ups.
            String phrase = Prefs.phrase(this);
            fire = fireFor(phrase);
            JSONArray g = new JSONArray();
            for (String p : phrasesFor(phrase)) g.put(p);
            for (String w : phrase.split(" ")) g.put(w);
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(getAssets().open("grammar_words.txt")))) {
                String w;
                while ((w = br.readLine()) != null) if (!w.trim().isEmpty()) g.put(w.trim());
            }
            g.put("[unk]");
            // Learned versions of how you say it, only used with the voice check on.
            learned = null;
            if (VoiceMatch.active(this)) {
                StringBuilder lb = new StringBuilder();
                for (String v : Prefs.variants(this)) { if (lb.length() > 0) lb.append('|'); lb.append(Pattern.quote(v)); }
                if (lb.length() > 0) learned = Pattern.compile("\\b(" + lb + ")\\b");
            }
            Recognizer rec = new Recognizer(model, 16000f, g.toString());
            if (spkModel != null && VoiceMatch.active(this)) rec.setSpeakerModel(spkModel);
            speech = new SpeechService(rec, 16000f);
            speech.startListening(this);
            paused = false;
            setStatus("Listening for “" + niceName(Prefs.phrase(this)) + "”");
            updateNotification("Listening for “" + niceName(Prefs.phrase(this)) + "”", false);
        } catch (Exception e) {
            speech = null;
            setStatus("Mic busy, retrying… (" + e.getMessage() + ")");
            main.postDelayed(this::startListening, 4000);
        }
    }

    private void stopListening() {
        if (speech != null) {
            try { speech.stop(); speech.shutdown(); } catch (Exception ignored) { }
            speech = null;
        }
    }

    // ---------- recognizer callbacks (main thread) ----------

    // Only finished sentences count: half-heard partial guesses flicker through
    // "hey claude" far too often while people are just talking.
    @Override public void onPartialResult(String hyp) { }
    @Override public void onResult(String hyp) { check(field(hyp, "text"), hyp); }
    @Override public void onFinalResult(String hyp) { check(field(hyp, "text"), hyp); }
    @Override public void onError(Exception e) {
        stopListening();
        setStatus("Mic error, retrying…");
        main.postDelayed(this::startListening, 3000);
    }
    @Override public void onTimeout() { stopListening(); startListening(); }

    private void check(String text, String hyp) {
        if (text == null || text.isEmpty() || paused) return;
        String t = text.replace("[unk]", "·").trim();
        if (!t.replace("·", "").trim().isEmpty()) {
            lastHeard = t;
            pokeUi();
        }
        String low = text.toLowerCase();
        if (!fire.matcher(low).find() && (learned == null || !learned.matcher(low).find())) return;
        if (VoiceMatch.active(this)) {
            float[] v = VoiceMatch.vector(hyp);
            if (v != null) {
                // No vector means the clip was too short to judge: let it through.
                float score = VoiceMatch.cosine(v, Prefs.voiceprint(this));
                lastScore = score;
                if (score < VoiceMatch.threshold(this)) {
                    setStatus("Heard the wake word, but not your voice. Still listening");
                    return;
                }
            }
        }
        trigger();
    }

    // ---------- the wake-up ----------

    private void trigger() {
        stopListening();
        paused = true;
        triggers++;
        if (Prefs.beep(this)) beep();
        wakeScreen();

        if (Prefs.commands(this)) {
            // Listen for a phone command; anything else becomes a Claude voice chat.
            busy = true;
            setStatus("Listening for a command…");
            updateNotification("Listening for a command…", true);
            main.postDelayed(() -> new Assistant(this, model, this::openClaude, opened -> {
                busy = false;
                if (!opened) { paused = true; resume(); }
            }).start(), 350);
            return;
        }
        openClaude();
    }

    /** Can a new text be read out right now? (listening, not in a chat or another command) */
    static boolean canRead() {
        WakeService w = instance;
        return w != null && running && !w.paused && !w.busy && w.speech != null;
    }

    static void readText(String sender, String text, android.app.Notification.Action reply) {
        main.post(() -> {
            WakeService w = instance;
            if (w == null || !canRead()) return;
            w.stopListening();
            w.paused = true;
            w.busy = true;
            w.setStatus("Reading a text from " + sender);
            new Assistant(w, w.model, w::openClaude, opened -> {
                w.busy = false;
                if (!opened) w.resume();
            }).incoming(sender, text, reply);
        });
    }

    /** Opens Claude and starts a voice chat, then waits for the chat to end. */
    private void openClaude() {
        paused = true;
        String method = Prefs.method(this);
        ClaudeTapper tapper = ClaudeTapper.instance;
        if (tapper != null && Prefs.autoVoice(this)) {
            // The helper can open apps from the background and press the voice button.
            main.postDelayed(() -> tapper.startVoice(method), 150);
        } else if (Settings.canDrawOverlays(this)) {
            // Android only lets a background app open another app while it is showing
            // something on screen, so flash a small "Hey Claude" bubble, then launch.
            showOverlay();
            main.postDelayed(() -> {
                String err = Launcher.launch(this, method);
                if (err != null) tapNotification(method, err);
            }, 250);
            main.postDelayed(this::hideOverlay, 3000);
        } else {
            tapNotification(method, "Turn on the voice starter or “Display over other apps” so this opens by itself");
        }

        int cd = Prefs.cooldown(this);
        resumeAt = System.currentTimeMillis() + cd * 1000L;
        main.removeCallbacks(resumeTask);
        main.postDelayed(resumeTask, cd * 1000L);
        main.removeCallbacks(tick);
        main.post(tick);
        updateNotification("Opened Claude. Listening again when the voice chat ends", true);
        watchChat();
    }

    // ---------- noticing the voice chat end ----------

    private AudioManager.AudioRecordingCallback recCb;
    private boolean sawChat;
    private final Runnable endCheck = this::chatMaybeEnded;

    /** Watches for Claude's voice chat to start using the mic, then to stop. */
    private void watchChat() {
        sawChat = false;
        try {
            AudioManager am = getSystemService(AudioManager.class);
            if (recCb == null) recCb = new AudioManager.AudioRecordingCallback() {
                @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                    if (!paused || speech != null) return;
                    if (!configs.isEmpty()) {
                        sawChat = true;
                        main.removeCallbacks(endCheck);
                    } else if (sawChat) {
                        // Give it a few seconds: the mic can blink off between turns.
                        main.removeCallbacks(endCheck);
                        main.postDelayed(endCheck, 4000);
                    }
                }
            };
            am.unregisterAudioRecordingCallback(recCb);
            am.registerAudioRecordingCallback(recCb, main);
        } catch (Exception ignored) { }
    }

    private void unwatchChat() {
        main.removeCallbacks(endCheck);
        if (recCb == null) return;
        try { getSystemService(AudioManager.class).unregisterAudioRecordingCallback(recCb); } catch (Exception ignored) { }
    }

    private void chatMaybeEnded() {
        if (!paused || !running || othersRecording() || claudeTalking()) {
            // Still going: check again shortly.
            if (paused && running && sawChat) main.postDelayed(endCheck, 3000);
            return;
        }
        if (!Prefs.chime(this)) return;   // chime off: fall back to the timer
        goodbye();
        resume();
    }

    /** Something is playing speech-type audio (Claude answering out loud). */
    private boolean claudeTalking() {
        try {
            for (AudioPlaybackConfiguration c : getSystemService(AudioManager.class).getActivePlaybackConfigurations()) {
                int u = c.getAudioAttributes().getUsage();
                if (u == AudioAttributes.USAGE_VOICE_COMMUNICATION || u == AudioAttributes.USAGE_ASSISTANT) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private void goodbye() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 400);
            main.postDelayed(tg::release, 900);
        } catch (Exception ignored) { }
    }

    private void resume() {
        main.removeCallbacks(resumeTask);
        main.removeCallbacks(tick);
        if (!running || busy) return;
        unwatchChat();
        // If Claude (or anything else) is still using the mic, e.g. you're mid voice
        // chat, wait instead of fighting it for the microphone.
        if (othersRecording() || claudeTalking()) {
            paused = true;
            setStatus("Waiting: the mic is in use (voice chat still going)");
            updateNotification("Waiting while the mic is in use", true);
            watchChat();
            sawChat = true;
            main.postDelayed(resumeTask, 10000);
            return;
        }
        paused = false;
        if (model == null) loadModel(); else startListening();
    }

    private boolean othersRecording() {
        try {
            AudioManager am = getSystemService(AudioManager.class);
            return speech == null && !am.getActiveRecordingConfigurations().isEmpty();
        } catch (Exception e) { return false; }
    }

    private void beep() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90);
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 250);
            main.postDelayed(tg::release, 600);
        } catch (Exception ignored) { }
    }

    @SuppressWarnings("deprecation")
    private void wakeScreen() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "heyclaude:wake");
            wl.acquire(5000);
        } catch (Exception ignored) { }
    }

    private void showOverlay() {
        hideOverlay();
        try {
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            TextView tv = new TextView(this);
            tv.setText("🎙  Maximus");
            tv.setTextColor(0xFFF3EDE7);
            tv.setTextSize(16);
            int pad = (int) (14 * getResources().getDisplayMetrics().density);
            tv.setPadding(pad * 2, pad, pad * 2, pad);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xF0221D19);
            bg.setCornerRadius(pad * 3);
            bg.setStroke(3, 0xFFE8875B);
            tv.setBackground(bg);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = pad * 6;
            wm.addView(tv, lp);
            overlay = tv;
        } catch (Exception ignored) { overlay = null; }
    }

    private void hideOverlay() {
        if (overlay == null) return;
        try { ((WindowManager) getSystemService(WINDOW_SERVICE)).removeView(overlay); } catch (Exception ignored) { }
        overlay = null;
    }

    // ---------- notifications ----------

    private void channels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel run = new NotificationChannel(CH_RUN, "Listening", NotificationManager.IMPORTANCE_LOW);
        run.setDescription("Shows while Maximus is listening");
        run.setShowBadge(false);
        nm.createNotificationChannel(run);
        NotificationChannel alert = new NotificationChannel(CH_ALERT, "Tap to talk", NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("Shown when Claude couldn't be opened automatically");
        nm.createNotificationChannel(alert);
    }

    private Notification runNotification(String text, boolean pausedNow) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, WakeService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CH_RUN)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Maximus")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build());
        if (pausedNow) {
            PendingIntent res = PendingIntent.getService(this, 2,
                    new Intent(this, WakeService.class).setAction(ACTION_RESUME), PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder(null, "Listen now", res).build());
        }
        return b.build();
    }

    private void updateNotification(String text, boolean pausedNow) {
        getSystemService(NotificationManager.class).notify(NOTIF_RUN, runNotification(text, pausedNow));
    }

    private void tapNotification(String method, String why) {
        Intent i = Launcher.intentFor(this, method);
        if (i == null) { setStatus("Claude app not found"); return; }
        PendingIntent pi = PendingIntent.getActivity(this, 3, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CH_ALERT)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Tap to talk to Claude")
                .setContentText(why)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_CALL)
                .build();
        getSystemService(NotificationManager.class).notify(NOTIF_TAP, n);
    }

    // ---------- helpers ----------

    private static String niceName(String p) {
        StringBuilder b = new StringBuilder();
        for (String w : p.split(" ")) if (!w.isEmpty()) { if (b.length() > 0) b.append(' '); b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)); }
        return b.toString();
    }

    private void setStatus(String s) { status = s; pokeUi(); }

    private static String field(String json, String key) {
        try { return new JSONObject(json).optString(key, ""); } catch (Exception e) { return ""; }
    }

    private static void copyAssets(AssetManager am, String path, File dest) throws Exception {
        String[] list = am.list(path);
        if (list == null || list.length == 0) {
            dest.getParentFile().mkdirs();
            try (InputStream in = am.open(path); OutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return;
        }
        dest.mkdirs();
        for (String name : list) copyAssets(am, path + "/" + name, new File(dest, name));
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static String read(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            return new String(in.readAllBytes());
        } catch (Exception e) { return ""; }
    }

    @Override
    public void onDestroy() {
        running = false;
        paused = false;
        busy = false;
        instance = null;
        Assistant.shutdownVoice();
        main.removeCallbacks(resumeTask);
        main.removeCallbacks(tick);
        unwatchChat();
        stopListening();
        hideOverlay();
        if (model != null) { model.close(); model = null; }
        if (spkModel != null) { spkModel.close(); spkModel = null; }
        setStatus("Off");
        super.onDestroy();
    }
}
