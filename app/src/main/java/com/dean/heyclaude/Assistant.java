package com.dean.heyclaude;

import android.Manifest;
import android.app.Notification;
import android.app.RemoteInput;
import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.telephony.SmsManager;
import android.view.KeyEvent;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What happens after the wake word: hear a command, do it (asking "send it?" where it
 * matters), or hand over to a Claude voice chat if it isn't a phone command.
 */
final class Assistant {
    interface Done { void done(boolean openedClaude); }

    static final String YT_MUSIC = "com.google.android.apps.youtube.music";
    static final String SPOTIFY = "com.spotify.music";
    static final String YOUTUBE = "com.google.android.youtube";
    static final String MAPS = "com.google.android.apps.maps";

    private final Context svc;
    private final Model vosk;
    private final Runnable openClaude;
    private final Done done;
    private final Handler main = new Handler(Looper.getMainLooper());
    private static TextToSpeech tts;
    private static boolean ttsReady;

    Assistant(Context svc, Model vosk, Runnable openClaude, Done done) {
        this.svc = svc;
        this.vosk = vosk;
        this.openClaude = openClaude;
        this.done = done;
    }

    static volatile String lastCommand = "";

    void start() {
        listen(3000, said -> {
            if (said == null) { note("Nothing said: opening Claude voice"); toClaude(); return; }
            CommandParser.Cmd c = CommandParser.parse(said);
            note("“" + said + "” → " + c.type);
            run(c, said);
        });
    }

    private void run(CommandParser.Cmd c, String said) {
        switch (c.type) {
            case EMERGENCY: emergency(); break;
            case CALL_911: confirm911("Call 911?"); break;
            case TEXT: text(c.rest); break;
            case CALL: call(c.rest); break;
            case NAVIGATE: navigate(c.rest); break;
            case OPEN: open(c.rest); break;
            case PLAY_QUERY: playQuery(c.rest, c.app); break;
            case PLAY: play(c.app); break;
            case PAUSE: key(KeyEvent.KEYCODE_MEDIA_PAUSE); finish(); break;
            case NEXT: key(KeyEvent.KEYCODE_MEDIA_NEXT); finish(); break;
            case PREV: key(KeyEvent.KEYCODE_MEDIA_PREVIOUS); finish(); break;
            case VOL_UP: volume(true); break;
            case VOL_DOWN: volume(false); break;
            case CLAUDE: toClaude(); break;
            case PARKED: parked(); break;
            default: toClaude(); break;   // a question for Claude: start a voice chat
        }
    }

    private void finish() { main.postDelayed(() -> done.done(false), 300); }
    private void toClaude() { openClaude.run(); done.done(true); }
    private void note(String s) { lastCommand = s; WakeService.pokeUi(); }

    // ---------- texting ----------

    private void text(String rest) {
        if (!has(Manifest.permission.READ_CONTACTS)) { sayThen("I need permission to see your contacts. Open Maximus to allow it.", this::finish); return; }
        List<String[]> people = contacts();
        List<String> names = new ArrayList<>();
        for (String[] p : people) names.add(p[0]);
        CommandParser.Match m = CommandParser.matchContact(rest, names);
        String number = CommandParser.digits(rest);
        if (m == null && number == null) { sayThen("I couldn't find " + rest + " in your contacts.", this::finish); return; }
        String who = m != null ? people.get(m.index)[0] : spaced(number);
        String to = m != null ? people.get(m.index)[1] : number;
        String body = m != null ? m.body : "";
        if (body.isEmpty()) {
            sayThen("What's the message for " + who + "?", () -> listen(4000, said -> {
                if (said == null || said.trim().isEmpty()) { sayThen("Okay, never mind.", this::finish); return; }
                confirmText(who, to, said.trim());
            }));
        } else confirmText(who, to, body);
    }

    private void confirmText(String who, String to, String body) {
        String msg = Character.toUpperCase(body.charAt(0)) + body.substring(1);
        sayThen("Text to " + who + ": " + msg + ". Send it?", () -> listen(4000, said -> {
            if (said != null && CommandParser.isYes(said)) {
                String err = sms(to, msg);
                sayThen(err == null ? "Sent." : "Sorry, it didn't send. " + err, this::finish);
            } else sayThen("Okay, I won't send it.", this::finish);
        }));
    }

    private String sms(String to, String msg) {
        if (!has(Manifest.permission.SEND_SMS)) return "I need permission to send texts. Open Maximus to allow it.";
        try {
            SmsManager sm = svc.getSystemService(SmsManager.class);
            sm.sendMultipartTextMessage(to, null, sm.divideMessage(msg), null, null);
            return null;
        } catch (Exception e) { return ""; }
    }

    // ---------- calls ----------

    private void call(String rest) {
        String number = CommandParser.digits(rest);
        String who = number != null ? spaced(number) : null;
        if (number == null) {
            if (!has(Manifest.permission.READ_CONTACTS)) { sayThen("I need permission to see your contacts. Open Maximus to allow it.", this::finish); return; }
            List<String[]> people = contacts();
            List<String> names = new ArrayList<>();
            for (String[] p : people) names.add(p[0]);
            CommandParser.Match m = CommandParser.matchContact(rest, names);
            if (m == null) { sayThen("I couldn't find " + rest + " in your contacts.", this::finish); return; }
            who = people.get(m.index)[0];
            number = people.get(m.index)[1];
        }
        String n = number;
        sayThen("Calling " + who + ".", () -> { dial(n); finish(); });
    }

    private void dial(String number) {
        boolean can = has(Manifest.permission.CALL_PHONE);
        Intent i = new Intent(can ? Intent.ACTION_CALL : Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)));
        launch(i);
    }

    // ---------- emergency ----------

    private void emergency() {
        List<String[]> people = Prefs.emergency(svc);
        if (people.isEmpty()) { confirm911("You haven't picked any emergency contacts. Do you want me to call 911?"); return; }
        sayThen("Emergency. In 3 seconds I'll text your emergency contacts where you are. Say cancel to stop.",
                () -> listen(3500, said -> {
                    if (said != null && CommandParser.isCancel(said)) { sayThen("Cancelled. Nothing was sent.", this::finish); return; }
                    location(loc -> {
                        String name = Prefs.myName(svc);
                        String where = loc == null ? "My location isn't available."
                                : "My location: https://maps.google.com/?q=" + String.format(Locale.US, "%.6f,%.6f", loc.getLatitude(), loc.getLongitude())
                                + (loc.hasAccuracy() ? " (within about " + Math.round(loc.getAccuracy()) + " m)" : "");
                        String msg = "EMERGENCY: " + (name.isEmpty() ? "I" : name) + " need" + (name.isEmpty() ? "" : "s")
                                + " help. " + where + " (Sent by voice from Maximus.)";
                        int sent = 0;
                        for (String[] p : people) if (sms(p[1], msg) == null) sent++;
                        String head = sent == 0 ? "I couldn't send the texts." : "Sent to " + sent + (sent == 1 ? " person." : " people.");
                        confirm911(head + " Do you want me to call 911?");
                    });
                }));
    }

    private void confirm911(String question) {
        sayThen(question, () -> listen(4000, said -> {
            if (said != null && CommandParser.isYes(said)) {
                sayThen("Calling 911. If your phone asks, tap the green call button.", () -> { dial("911"); finish(); });
            } else sayThen("Okay. I'm here if you need me.", this::finish);
        }));
    }

    interface LocCb { void got(Location l); }

    @SuppressWarnings("MissingPermission")
    private void location(LocCb cb) {
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION) && !has(Manifest.permission.ACCESS_COARSE_LOCATION)) { cb.got(null); return; }
        LocationManager lm = svc.getSystemService(LocationManager.class);
        Location last = null;
        try {
            for (String pr : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(pr);
                if (l != null && (last == null || l.getTime() > last.getTime())) last = l;
            }
        } catch (Exception ignored) { }
        final Location fallback = last;
        final boolean[] answered = {false};
        CancellationSignal cs = new CancellationSignal();
        Runnable timeout = () -> { if (!answered[0]) { answered[0] = true; cs.cancel(); cb.got(fallback); } };
        main.postDelayed(timeout, 8000);
        try {
            String pr = lm.hasProvider(LocationManager.FUSED_PROVIDER) ? LocationManager.FUSED_PROVIDER : LocationManager.GPS_PROVIDER;
            lm.getCurrentLocation(pr, cs, svc.getMainExecutor(), l -> {
                if (answered[0]) return;
                answered[0] = true;
                main.removeCallbacks(timeout);
                cb.got(l != null ? l : fallback);
            });
        } catch (Exception e) {
            main.removeCallbacks(timeout);
            if (!answered[0]) { answered[0] = true; cb.got(fallback); }
        }
    }

    // ---------- parking ----------

    /** Called when the car disconnects: remember where you are. */
    void saveParking(Runnable after) {
        location(l -> {
            if (l != null) Prefs.parked(svc, String.format(Locale.US, "%.6f,%.6f,%d", l.getLatitude(), l.getLongitude(), System.currentTimeMillis()));
            after.run();
        });
    }

    private void parked() {
        String[] p = Prefs.parked(svc).split(",");
        if (p.length < 3) { sayThen("I don't have a parking spot saved yet. I save it when your phone disconnects from the car.", this::finish); return; }
        long mins = (System.currentTimeMillis() - Long.parseLong(p[2])) / 60000;
        String ago = mins < 2 ? "just now" : mins < 90 ? mins + " minutes ago" : (mins / 60) + " hours ago";
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + p[0] + "," + p[1] + "?q=" + p[0] + "," + p[1] + "(" + Uri.encode("My car") + ")"));
        if (installed(MAPS)) i.setPackage(MAPS);
        sayThen("You parked " + ago + ". Here it is on the map.", () -> { launch(i); finish(); });
    }

    // ---------- reading texts out loud ----------

    /** A text came in: read it, and let you reply by voice. */
    void incoming(String sender, String text, Notification.Action reply) {
        String end = reply != null ? " Say reply to answer." : "";
        sayThen("Text from " + sender + ": " + text + "." + end, () -> {
            if (reply == null) { finish(); return; }
            listen(3000, said -> {
                String t = said == null ? "" : CommandParser.normalize(said);
                if (!t.matches("^(reply|respond|answer|text back|write back|tell (him|her|them)).*")) { finish(); return; }
                String body = t.replaceFirst("^(reply|respond|answer|text back|write back|tell (him|her|them))( back)?( with| saying| that)?", "").trim();
                if (body.isEmpty()) {
                    sayThen("What's your reply?", () -> listen(4000, r -> {
                        if (r == null || r.trim().isEmpty()) { sayThen("Okay, never mind.", this::finish); return; }
                        confirmReply(sender, r.trim(), reply);
                    }));
                } else confirmReply(sender, body, reply);
            });
        });
    }

    private void confirmReply(String sender, String body, Notification.Action reply) {
        String msg = Character.toUpperCase(body.charAt(0)) + body.substring(1);
        sayThen("Reply to " + sender + ": " + msg + ". Send it?", () -> listen(4000, said -> {
            if (said != null && CommandParser.isYes(said)) {
                boolean ok = sendReply(reply, msg);
                sayThen(ok ? "Sent." : "Sorry, it didn't send.", this::finish);
            } else sayThen("Okay, I won't send it.", this::finish);
        }));
    }

    private boolean sendReply(Notification.Action a, String msg) {
        try {
            RemoteInput[] ins = a.getRemoteInputs();
            Intent fill = new Intent();
            Bundle res = new Bundle();
            for (RemoteInput ri : ins) res.putCharSequence(ri.getResultKey(), msg);
            RemoteInput.addResultsToIntent(ins, fill, res);
            a.actionIntent.send(svc, 0, fill);
            return true;
        } catch (Exception e) { return false; }
    }

    // ---------- apps, music, maps ----------

    private void navigate(String dest) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(dest)));
        if (installed(MAPS)) i.setPackage(MAPS);
        else i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(dest)));
        Intent go = i;
        sayThen("Getting directions to " + dest + ".", () -> { launch(go); finish(); });
    }

    private void open(String name) {
        String pkg = findApp(name);
        if (pkg == null) { sayThen("I couldn't find an app called " + name + ".", this::finish); return; }
        Intent i = svc.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) { sayThen("I can't open " + name + ".", this::finish); return; }
        launch(i);
        finish();
    }

    private void play(String app) {
        String pkg = app == null ? null : pkgFor(app);
        AudioManager am = svc.getSystemService(AudioManager.class);
        if (pkg == null) {
            key(KeyEvent.KEYCODE_MEDIA_PLAY);
            // Nothing picked it up? Start your music app instead.
            main.postDelayed(() -> {
                if (!am.isMusicActive()) startMusicApp(defaultMusic(), null);
                finish();
            }, 1500);
            return;
        }
        startMusicApp(pkg, null);
        finish();
    }

    private void playQuery(String what, String app) {
        String pkg = app != null ? pkgFor(app) : defaultMusic();
        if (pkg == null) { sayThen("I couldn't find a music app.", this::finish); return; }
        sayThen("Playing " + what + ".", () -> { startMusicApp(pkg, what); finish(); });
    }

    /** Asks the music app to play something ("" = whatever it likes). */
    private void startMusicApp(String pkg, String query) {
        if (pkg == null) return;
        Intent i = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(pkg)
                .putExtra(SearchManager.QUERY, query == null ? "" : query);
        if (query != null) i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
        if (svc.getPackageManager().resolveActivity(i, 0) == null) i = svc.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) launch(i);
    }

    private String defaultMusic() {
        if (installed(YT_MUSIC)) return YT_MUSIC;
        if (installed(SPOTIFY)) return SPOTIFY;
        return null;
    }

    private String pkgFor(String app) {
        String p = "spotify".equals(app) ? SPOTIFY : "youtube".equals(app) ? YOUTUBE : YT_MUSIC;
        return installed(p) ? p : defaultMusic();
    }

    private void key(int code) {
        AudioManager am = svc.getSystemService(AudioManager.class);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    private void volume(boolean up) {
        AudioManager am = svc.getSystemService(AudioManager.class);
        int dir = up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
        for (int i = 0; i < 3; i++) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, i == 2 ? AudioManager.FLAG_SHOW_UI : 0);
        finish();
    }

    /** Matches what you said against the names of your installed apps. */
    private String findApp(String said) {
        String s = CommandParser.normName(said).replaceFirst("^the ", "").replaceFirst(" app$", "");
        if (s.matches("(youtube music|yt music|you tube music)")) return installed(YT_MUSIC) ? YT_MUSIC : null;
        if (s.matches("(maps|google maps)") && installed(MAPS)) return MAPS;
        PackageManager pm = svc.getPackageManager();
        List<ResolveInfo> apps = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        String best = null;
        int bestScore = 0;
        String sNoSpace = s.replace(" ", "");
        for (ResolveInfo ri : apps) {
            String label = CommandParser.normName(String.valueOf(ri.loadLabel(pm)));
            String lNoSpace = label.replace(" ", "");
            int score = label.equals(s) || lNoSpace.equals(sNoSpace) ? 3
                    : label.startsWith(s) || lNoSpace.startsWith(sNoSpace) ? 2
                    : label.contains(s) || s.contains(label) && label.length() >= 3 ? 1 : 0;
            if (score > bestScore) { bestScore = score; best = ri.activityInfo.packageName; }
        }
        return best;
    }

    // ---------- contacts ----------

    /** [name, number] for everyone with a phone number, best number per person. */
    private List<String[]> contacts() {
        List<String[]> out = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        String[] proj = {ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.TYPE};
        String order = ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY + " DESC, "
                + "(" + ContactsContract.CommonDataKinds.Phone.TYPE + "=" + ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE + ") DESC, "
                + ContactsContract.CommonDataKinds.Phone.TIMES_CONTACTED + " DESC";
        try (Cursor c = svc.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj, null, null, order)) {
            while (c != null && c.moveToNext()) {
                String name = c.getString(0), num = c.getString(1);
                if (name == null || num == null) continue;
                String key = name.toLowerCase(Locale.US);
                if (seen.contains(key)) continue;
                seen.add(key);
                out.add(new String[]{name, num});
            }
        } catch (Exception ignored) { }
        return out;
    }

    // ---------- helpers ----------

    private boolean has(String perm) { return svc.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED; }

    private boolean installed(String pkg) {
        try { svc.getPackageManager().getApplicationInfo(pkg, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    /** Open things through the accessibility helper when it's on: it may open apps from the background. */
    private void launch(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Context c = ClaudeTapper.instance != null ? ClaudeTapper.instance : svc;
        try { c.startActivity(i); } catch (Exception e) {
            try { svc.startActivity(i); } catch (Exception ignored) { }
        }
    }

    private static String spaced(String digits) { return digits.replaceAll("(.)", "$1 ").trim(); }

    // ---------- speaking ----------

    private void sayThen(String text, Runnable then) {
        main.post(() -> {
            if (tts != null && ttsReady) { speak(text, then); return; }
            if (tts == null) {
                tts = new TextToSpeech(svc.getApplicationContext(), status -> {
                    ttsReady = status == TextToSpeech.SUCCESS;
                    main.post(() -> { if (ttsReady) speak(text, then); else then.run(); });
                });
            } else main.postDelayed(() -> sayThen(text, then), 300);
        });
    }

    private void speak(String text, Runnable then) {
        tts.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        String id = "hc" + System.nanoTime();
        final boolean[] fired = {false};
        Runnable once = () -> { if (!fired[0]) { fired[0] = true; then.run(); } };
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String u) { }
            @Override public void onDone(String u) { if (id.equals(u)) main.postDelayed(once, 250); }
            @SuppressWarnings("deprecation") @Override public void onError(String u) { if (id.equals(u)) main.post(once); }
        });
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id);
        // Safety net if the speech engine never reports back.
        main.postDelayed(once, 2500 + text.length() * 90L);
    }

    static void shutdownVoice() {
        if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) { } tts = null; ttsReady = false; }
    }

    // ---------- listening for one answer ----------

    interface Heard { void heard(String text); }

    /** Listens for one thing you say. null = you said nothing within the wait. */
    private void listen(long waitMs, Heard cb) {
        main.post(() -> {
            if (SpeechRecognizer.isRecognitionAvailable(svc)) googleEar(waitMs, cb);
            else voskEar(waitMs, cb);
        });
    }

    private void googleEar(long waitMs, Heard cb) {
        final boolean[] fin = {false};
        final boolean[] spoke = {false};
        SpeechRecognizer sr;
        try { sr = SpeechRecognizer.createSpeechRecognizer(svc); }
        catch (Exception e) { voskEar(waitMs, cb); return; }
        Runnable[] quiet = new Runnable[1];
        Heard end = t -> {
            if (fin[0]) return;
            fin[0] = true;
            main.removeCallbacks(quiet[0]);
            main.post(() -> { try { sr.destroy(); } catch (Exception ignored) { } });
            cb.heard(t);
        };
        quiet[0] = () -> { if (!spoke[0]) { try { sr.cancel(); } catch (Exception ignored) { } end.heard(null); } };
        sr.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle b) { }
            @Override public void onBeginningOfSpeech() { spoke[0] = true; main.removeCallbacks(quiet[0]); }
            @Override public void onRmsChanged(float v) { }
            @Override public void onBufferReceived(byte[] b) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle b) { }
            @Override public void onEvent(int t, Bundle b) { }
            @Override public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                end.heard(r == null || r.isEmpty() || r.get(0).trim().isEmpty() ? null : r.get(0));
            }
            @Override public void onError(int code) {
                if (fin[0]) return;
                if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) { end.heard(null); return; }
                // Google's recognizer isn't usable right now: use the offline one.
                fin[0] = true;
                main.removeCallbacks(quiet[0]);
                main.post(() -> { try { sr.destroy(); } catch (Exception ignored) { } voskEar(waitMs, cb); });
            }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, svc.getPackageName());
        try { sr.startListening(i); } catch (Exception e) { fin[0] = true; voskEar(waitMs, cb); return; }
        main.postDelayed(quiet[0], waitMs + 1200);
        main.postDelayed(() -> { if (!fin[0]) { try { sr.stopListening(); } catch (Exception ignored) { } } }, 15000);
    }

    /** Offline fallback: the same voice model as the wake word, but free speech. */
    private void voskEar(long waitMs, Heard cb) {
        if (vosk == null) { cb.heard(null); return; }
        final boolean[] fin = {false};
        final boolean[] spoke = {false};
        final SpeechService[] ss = new SpeechService[1];
        Runnable[] quiet = new Runnable[1];
        Heard end = t -> {
            if (fin[0]) return;
            fin[0] = true;
            main.removeCallbacks(quiet[0]);
            main.post(() -> { try { ss[0].stop(); ss[0].shutdown(); } catch (Exception ignored) { } });
            cb.heard(t);
        };
        quiet[0] = () -> { if (!spoke[0]) end.heard(null); };
        try {
            ss[0] = new SpeechService(new Recognizer(vosk, 16000f), 16000f);
            ss[0].startListening(new org.vosk.android.RecognitionListener() {
                @Override public void onPartialResult(String h) {
                    if (!field(h, "partial").isEmpty()) { spoke[0] = true; main.removeCallbacks(quiet[0]); }
                }
                @Override public void onResult(String h) { String t = field(h, "text"); if (!t.isEmpty()) end.heard(t); }
                @Override public void onFinalResult(String h) { String t = field(h, "text"); end.heard(t.isEmpty() ? null : t); }
                @Override public void onError(Exception e) { end.heard(null); }
                @Override public void onTimeout() { end.heard(null); }
            }, 12000);
        } catch (Exception e) { cb.heard(null); return; }
        main.postDelayed(quiet[0], waitMs + 1200);
    }

    private static String field(String json, String key) {
        try { return new JSONObject(json).optString(key, ""); } catch (Exception e) { return ""; }
    }
}
