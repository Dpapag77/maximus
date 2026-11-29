package com.dean.heyclaude;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.SpeakerModel;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * "Teach my voice": you say the wake word 5 times and read 3 short sentences. It saves a
 * voiceprint (so only you can wake it) and the ways it hears you say the wake word.
 */
public class TeachActivity extends Activity {
    private static final int WAKE_TAKES = 5;
    private static final String[] SENTENCES = {
            "Text Mom I'm on my way home.",
            "Play some music and turn it up a little.",
            "Take me home and call me when you get there.",
    };
    private static final Set<String> TOO_COMMON = new java.util.HashSet<>(java.util.Arrays.asList(
            "hey", "hi", "okay", "ok", "the", "a", "i", "it", "you", "yeah", "yes", "no", "oh", "um", "uh", "and", "so"));

    private final Handler main = new Handler(Looper.getMainLooper());
    private float dp;
    private TextView stepTv, promptTv, statusTv;
    private Button btn;
    private Model model;
    private SpeakerModel spk;
    private SpeechService ss;
    private String grammar;
    private Pattern fire;
    private String phrase;
    private int step = -1, tries;
    private final List<float[]> vecs = new ArrayList<>();
    private final Set<String> variants = new LinkedHashSet<>();
    private int heardRight;
    private boolean wasListening, finished;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dp = getResources().getDisplayMetrics().density;
        phrase = Prefs.phrase(this);
        fire = WakeService.fireFor(phrase);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(22), px(40), px(22), px(30));
        TextView title = text("Teach my voice", 28, 0xFFF3EDE7);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        root.addView(title);
        TextView intro = text("Find a quiet spot. You'll say your wake word " + WAKE_TAKES + " times, then read "
                + SENTENCES.length + " short sentences. Talk the way you normally would in the car. "
                + "Wait for the beep each time.", 15, 0xFFA89F96);
        intro.setPadding(0, px(6), 0, px(26));
        root.addView(intro);
        stepTv = text("", 14, 0xFFE8875B);
        root.addView(stepTv);
        promptTv = text("Getting ready…", 30, 0xFFF3EDE7);
        promptTv.setPadding(0, px(10), 0, px(16));
        promptTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        root.addView(promptTv);
        statusTv = text("", 16, 0xFFA89F96);
        statusTv.setMinHeight(px(60));
        root.addView(statusTv);
        btn = new Button(this);
        btn.setAllCaps(false);
        btn.setTextSize(18);
        btn.setTextColor(0xFF14110F);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFE8875B);
        bg.setCornerRadius(px(28));
        btn.setBackground(bg);
        btn.setText("Start");
        btn.setEnabled(false);
        btn.setOnClickListener(v -> {
            if (finished) { finish(); return; }
            btn.setEnabled(false);
            next();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(58));
        lp.topMargin = px(20);
        root.addView(btn, lp);
        root.setBackgroundColor(0xFF14110F);
        setContentView(root);

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            promptTv.setText("Microphone needed");
            statusTv.setText("Allow the microphone in Maximus first, then come back.");
            return;
        }
        // The listener and this screen can't both use the mic.
        wasListening = WakeService.running;
        if (wasListening) startService(new Intent(this, WakeService.class).setAction(WakeService.ACTION_STOP));
        new Thread(this::load).start();
    }

    private void load() {
        try {
            model = new Model(Models.ensure(this, Models.SPEECH, Models.SPEECH_VERSION).getAbsolutePath());
            spk = new SpeakerModel(Models.ensure(this, Models.SPEAKER, Models.SPEAKER_VERSION).getAbsolutePath());
            JSONArray g = new JSONArray();
            for (String p : WakeService.phrasesFor(phrase)) g.put(p);
            for (String w : phrase.split(" ")) g.put(w);
            try (BufferedReader br = new BufferedReader(new InputStreamReader(getAssets().open("grammar_words.txt")))) {
                String w;
                while ((w = br.readLine()) != null) if (!w.trim().isEmpty()) g.put(w.trim());
            }
            g.put("[unk]");
            grammar = g.toString();
            main.post(() -> {
                promptTv.setText("Ready when you are");
                btn.setText("Start");
                btn.setEnabled(true);
            });
        } catch (Throwable t) {
            main.post(() -> { promptTv.setText("Something went wrong"); statusTv.setText(String.valueOf(t.getMessage())); });
        }
    }

    private int total() { return WAKE_TAKES + SENTENCES.length; }
    private boolean isWake(int s) { return s < WAKE_TAKES; }

    private void next() {
        step++;
        tries = 0;
        if (step >= total()) { done(); return; }
        record();
    }

    private void record() {
        boolean wake = isWake(step);
        stepTv.setText("Step " + (step + 1) + " of " + total());
        promptTv.setText(wake ? "Say: “" + cap(phrase) + "”" : "Read: “" + SENTENCES[step - WAKE_TAKES] + "”");
        statusTv.setText("Get ready…");
        main.postDelayed(() -> {
            beep();
            statusTv.setText("Listening…");
            main.postDelayed(this::startRec, 250);
        }, 900);
    }

    private void startRec() {
        try {
            boolean wake = isWake(step);
            // Wake word clips use the same word list as the real listener, so we learn how it hears you.
            Recognizer rec = wake ? new Recognizer(model, 16000f, grammar) : new Recognizer(model, 16000f);
            rec.setSpeakerModel(spk);
            ss = new SpeechService(rec, 16000f);
            final boolean[] got = {false};
            ss.startListening(new RecognitionListener() {
                @Override public void onPartialResult(String h) { }
                @Override public void onResult(String h) { if (!got[0] && take(h)) got[0] = true; }
                @Override public void onFinalResult(String h) { if (!got[0]) { got[0] = true; if (!take(h)) retry("I didn't catch that."); } }
                @Override public void onError(Exception e) { if (!got[0]) { got[0] = true; retry("Mic problem, trying again."); } }
                @Override public void onTimeout() { if (!got[0]) { got[0] = true; retry("I didn't hear anything."); } }
            }, 7000);
        } catch (Exception e) {
            retry("Mic busy, trying again.");
        }
    }

    /** One clip finished. Returns false if it was empty. */
    private boolean take(String hyp) {
        String text;
        float[] v = VoiceMatch.vector(hyp);
        try { text = new JSONObject(hyp).optString("text", "").replace("[unk]", "").trim(); } catch (Exception e) { text = ""; }
        if (text.isEmpty() && v == null) return false;
        stopRec();
        if (v != null) vecs.add(v);
        if (isWake(step)) {
            boolean right = fire.matcher(text).find();
            if (right) heardRight++;
            else if (!text.isEmpty() && text.split(" ").length <= 3 && !TOO_COMMON.contains(text)) variants.add(text);
            statusTv.setText(right ? "Heard it ✓" : "I heard “" + text + "”. That's okay, I'll remember you say it like that.");
        } else statusTv.setText("Got it ✓");
        main.postDelayed(this::next, 1100);
        return true;
    }

    private void retry(String why) {
        stopRec();
        tries++;
        if (tries >= 3) { statusTv.setText(why + " Skipping this one."); main.postDelayed(this::next, 1300); return; }
        statusTv.setText(why + " Let's try that again.");
        main.postDelayed(this::record, 1300);
    }

    private void stopRec() {
        SpeechService s = ss;
        ss = null;
        if (s != null) main.post(() -> { try { s.stop(); s.shutdown(); } catch (Exception ignored) { } });
    }

    private void done() {
        finished = true;
        stepTv.setText("");
        if (vecs.size() < 4) {
            promptTv.setText("Not enough to go on");
            statusTv.setText("I only caught " + vecs.size() + " clips. Try again somewhere quieter.");
            btn.setText("Close");
            btn.setEnabled(true);
            return;
        }
        float[] print = VoiceMatch.average(vecs);
        Prefs.voiceprint(this, print);
        Prefs.variants(this, new ArrayList<>(variants));
        Prefs.voiceOnly(this, true);
        promptTv.setText("All done!");
        StringBuilder s = new StringBuilder("Maximus now only wakes up for your voice. You can turn that off or make it stricter in the app.\n\n");
        s.append("It heard your wake word right ").append(heardRight).append(" of ").append(WAKE_TAKES).append(" times.");
        if (!variants.isEmpty()) s.append(" It also learned that it sometimes hears you say “")
                .append(String.join("” or “", variants)).append("”, and will count those too.");
        statusTv.setText(s.toString());
        btn.setText("Done");
        btn.setEnabled(true);
    }

    @Override
    protected void onDestroy() {
        SpeechService s = ss;
        ss = null;
        if (s != null) { try { s.stop(); s.shutdown(); } catch (Exception ignored) { } }
        main.removeCallbacksAndMessages(null);
        if (spk != null) spk.close();
        if (model != null) model.close();
        // Pick up listening again if it was on before.
        if (wasListening && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            try { startForegroundService(new Intent(this, WakeService.class)); } catch (Exception ignored) { }
        }
        super.onDestroy();
    }

    private void beep() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 70);
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 180);
            main.postDelayed(tg::release, 500);
        } catch (Exception ignored) { }
    }

    private static String cap(String p) {
        StringBuilder b = new StringBuilder();
        for (String w : p.split(" ")) if (!w.isEmpty()) { if (b.length() > 0) b.append(' '); b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)); }
        return b.toString();
    }

    private int px(int v) { return (int) (v * dp + 0.5f); }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.START);
        t.setLineSpacing(0, 1.15f);
        return t;
    }
}
