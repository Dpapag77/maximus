package com.dean.heyclaude;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.text.InputType;
import android.widget.EditText;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity implements WakeService.Listener {
    static final String EXTRA_PICK = "pick";
    private static final int C_TEXT = 0xFFF3EDE7, C_MUTED = 0xFFA89F96, C_CARD = 0xFF221D19,
            C_ACCENT = 0xFFE8875B, C_OK = 0xFF7DC48F;
    private float dp;
    private TextView phraseTv, carTv, voiceTv;
    private Switch voiceSw;
    private RadioGroup levelRg;
    private TextView contactsTv, smsTv, callTv, locTv, notifAccessTv, emergencyTv, nameTv, cmdTv;
    private Switch carSw;
    private static volatile Set<String> vocab;
    private TextView statusTv, heardTv, micTv, notifTv, helperTv, overlayTv, claudeTv, targetTv, resultTv;
    private Button toggle;
    private List<Launcher.Shortcut> shortcuts;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        shortcuts = Launcher.claudeShortcuts(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(18), px(28), px(18), px(40));

        TextView title = text("Maximus", 30, C_TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        root.addView(title);
        TextView sub = text("Say your wake word and a Claude voice chat starts, or tell it to do things on your phone. No buttons, no hands. "
                + "Listening happens on your phone, offline.", 15, C_MUTED);
        sub.setPadding(0, px(4), 0, px(14));
        root.addView(sub);

        // ---- status card ----
        LinearLayout status = card(root);
        statusTv = text("", 20, C_TEXT);
        status.addView(statusTv);
        heardTv = text("", 14, C_MUTED);
        heardTv.setPadding(0, px(4), 0, px(4));
        status.addView(heardTv);
        resultTv = text("", 14, C_MUTED);
        resultTv.setPadding(0, 0, 0, px(12));
        status.addView(resultTv);
        toggle = button("Start listening", true);
        toggle.setOnClickListener(v -> toggle());
        status.addView(toggle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(56)));

        // ---- setup card ----
        LinearLayout setup = card(root);
        setup.addView(heading("Setup (one time)"));
        micTv = row(setup, "Microphone", "Grant", v -> requestPermissions(
                new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1));
        notifTv = row(setup, "Notifications", "Grant", v -> requestPermissions(
                new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2));
        helperTv = row(setup, "Voice starter\n(Accessibility: presses Claude's voice button)", "Open", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        TextView restricted = text("If Android greys it out or says “Restricted setting”: tap App info, "
                + "then the ⋮ menu at the top right, then “Allow restricted settings”, then try again.", 13, C_MUTED);
        restricted.setPadding(0, 0, 0, px(4));
        setup.addView(restricted);
        row(setup, "App info", "Open", v -> openAppInfo());
        row(setup, "Battery: set to Unrestricted\n(so Android doesn't put it to sleep)", "Open", v -> openAppInfo());
        overlayTv = row(setup, "Display over other apps\n(backup if the voice starter is off)", "Open", v ->
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))));
        claudeTv = text("", 13, C_MUTED);
        claudeTv.setPadding(0, px(8), 0, 0);
        setup.addView(claudeTv);

        // ---- voice mode card ----
        LinearLayout voice = card(root);
        voice.addView(heading("Start voice mode"));
        Switch auto = new Switch(this);
        auto.setText("Press Claude's voice button for me");
        auto.setTextColor(C_TEXT);
        auto.setTextSize(16);
        auto.setChecked(Prefs.autoVoice(this));
        auto.setOnCheckedChangeListener((CompoundButton cb, boolean on) -> Prefs.autoVoice(this, on));
        voice.addView(auto);
        targetTv = text("", 14, C_MUTED);
        targetTv.setPadding(0, px(6), 0, px(6));
        voice.addView(targetTv);
        TextView teachHint = text("It looks for a button with “voice” in its name. If it presses the wrong "
                + "thing or nothing at all, tap Teach it: Claude opens, then you pick the voice mode button "
                + "from a list.", 13, C_MUTED);
        teachHint.setPadding(0, 0, 0, px(10));
        voice.addView(teachHint);
        LinearLayout teachRow = new LinearLayout(this);
        teachRow.setOrientation(LinearLayout.HORIZONTAL);
        Button teach = button("Teach it", false);
        teach.setOnClickListener(v -> {
            ClaudeTapper t = ClaudeTapper.instance;
            if (t == null) { needHelper(); return; }
            t.teach(Prefs.method(this));
        });
        Button forget = button("Use best guess", false);
        forget.setOnClickListener(v -> {
            Prefs.target(this, "");
            onUpdate();
            Toast.makeText(this, "Back to looking for “voice”.", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, px(50), 1);
        half.rightMargin = px(6);
        teachRow.addView(teach, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, px(50), 1);
        half2.leftMargin = px(6);
        teachRow.addView(forget, half2);
        voice.addView(teachRow);
        Button test = button("Test it now", true);
        test.setOnClickListener(v -> testNow());
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52));
        tl.topMargin = px(12);
        voice.addView(test, tl);

        // ---- your voice card ----
        LinearLayout vc = card(root);
        vc.addView(heading("Your voice"));
        voiceTv = text("", 14, C_MUTED);
        voiceTv.setPadding(0, 0, 0, px(8));
        vc.addView(voiceTv);
        Button teachVoice = button("Teach my voice", true);
        teachVoice.setOnClickListener(v -> startActivity(new Intent(this, TeachActivity.class)));
        vc.addView(teachVoice, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)));
        voiceSw = new Switch(this);
        voiceSw.setText("Only wake up for my voice");
        voiceSw.setTextColor(C_TEXT);
        voiceSw.setTextSize(16);
        voiceSw.setPadding(0, px(12), 0, px(4));
        voiceSw.setChecked(Prefs.voiceOnly(this));
        voiceSw.setOnCheckedChangeListener((cb, on) -> {
            if (on && Prefs.voiceprint(this) == null) { cb.setChecked(false); toast("Tap “Teach my voice” first."); return; }
            Prefs.voiceOnly(this, on);
            reloadListener();
            onUpdate();
        });
        vc.addView(voiceSw);
        TextView lvlHint = text("How picky should it be?", 14, C_TEXT);
        lvlHint.setPadding(0, px(8), 0, 0);
        vc.addView(lvlHint);
        levelRg = new RadioGroup(this);
        levelRg.setOrientation(RadioGroup.HORIZONTAL);
        String[] lv = {"Relaxed", "Normal", "Strict"};
        for (int i = 0; i < lv.length; i++) {
            RadioButton r = radio(lv[i]);
            r.setTag(i);
            levelRg.addView(r);
            if (i == Prefs.voiceLevel(this)) r.setChecked(true);
        }
        levelRg.setOnCheckedChangeListener((g, idv) -> {
            RadioButton r = g.findViewById(idv);
            if (r != null && r.isChecked()) Prefs.voiceLevel(this, (Integer) r.getTag());
        });
        vc.addView(levelRg);
        vc.addView(pad(text("If it ignores you sometimes, pick Relaxed or teach it again in the car. "
                + "If other people can still wake it, pick Strict. It saves only a list of numbers "
                + "describing your voice, never recordings, and it all stays on your phone.", 13, C_MUTED), 4, 8));
        Button forgetVoice = button("Forget my voice", false);
        forgetVoice.setOnClickListener(v -> {
            Prefs.voiceprint(this, null);
            Prefs.variants(this, new ArrayList<>());
            Prefs.voiceOnly(this, false);
            reloadListener();
            onUpdate();
            toast("Forgot your voice.");
        });
        vc.addView(forgetVoice, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(48)));

        // ---- wake word card ----
        LinearLayout ww = card(root);
        ww.addView(heading("Wake word"));
        phraseTv = text("", 18, C_TEXT);
        phraseTv.setPadding(0, 0, 0, px(6));
        ww.addView(phraseTv);
        TextView wwHint = text("Two or three words work best, like “hey jarvis” or “okay buddy”. "
                + "Avoid things you say a lot, or it'll go off by accident.", 13, C_MUTED);
        wwHint.setPadding(0, 0, 0, px(10));
        ww.addView(wwHint);
        LinearLayout wwRow = new LinearLayout(this);
        Button change = button("Change", false);
        change.setOnClickListener(v -> changePhrase());
        Button reset = button("Back to Hey Claude", false);
        reset.setOnClickListener(v -> setPhrase(WakeService.DEFAULT_PHRASE));
        wwRow.addView(change, half(true));
        wwRow.addView(reset, half(false));
        ww.addView(wwRow);

        // ---- car mode card ----
        LinearLayout carCard = card(root);
        carCard.addView(heading("Car mode"));
        carSw = new Switch(this);
        carSw.setText("Only listen while connected to my car");
        carSw.setTextColor(C_TEXT);
        carSw.setTextSize(16);
        carSw.setChecked(Prefs.carMode(this));
        carSw.setOnCheckedChangeListener((cb, on) -> {
            if (on && Prefs.carAddress(this).isEmpty()) { cb.setChecked(false); pickCar(); return; }
            Prefs.carMode(this, on);
            onUpdate();
        });
        carCard.addView(carSw);
        carTv = text("", 14, C_MUTED);
        carTv.setPadding(0, px(6), 0, px(6));
        carCard.addView(carTv);
        TextView carHint = text("When your car's Bluetooth connects, it starts listening by itself "
                + "(your screen lights up for a second). When the car disconnects, it stops, which saves battery. "
                + "Needs the voice starter switched on.", 13, C_MUTED);
        carHint.setPadding(0, 0, 0, px(10));
        carCard.addView(carHint);
        Button pick = button("Pick my car", false);
        pick.setOnClickListener(v -> pickCar());
        carCard.addView(pick, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(50)));

        // ---- locked phone card ----
        LinearLayout lock = card(root);
        lock.addView(heading("If your phone is locked"));
        lock.addView(text("Android won't let any app open past your lock screen. The fix is to make your car "
                + "a trusted device, so the phone stays unlocked while it's connected to the car.\n\n"
                + "On a Pixel: Settings → Security & privacy → More security & privacy → Extend Unlock → "
                + "Trusted devices → add your car.", 14, C_MUTED));
        Button sec = button("Open security settings", false);
        sec.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(50));
        sl.topMargin = px(10);
        lock.addView(sec, sl);

        // ---- phone commands card ----
        LinearLayout cmds = card(root);
        cmds.addView(heading("Phone commands"));
        Switch cmdSw = new Switch(this);
        cmdSw.setText("After the beep, listen for a command");
        cmdSw.setTextColor(C_TEXT);
        cmdSw.setTextSize(16);
        cmdSw.setChecked(Prefs.commands(this));
        cmdSw.setOnCheckedChangeListener((cb, on) -> Prefs.commands(this, on));
        cmds.addView(cmdSw);
        cmds.addView(pad(text("Say the wake word, wait for the beep, then say a command. "
                + "If you say something else, or nothing for a few seconds, it opens a Claude voice chat like before.\n\n"
                + "• “Text Mom I'm on my way” (it reads it back; say “yes” to send)\n"
                + "• “Call Mom”\n"
                + "• “Open YouTube Music” · “Play Purple Rain” · “Play Prince on Spotify”\n"
                + "• “Pause” · “Play” · “Skip” · “Go back” · “Turn it up” · “Turn it down”\n"
                + "• “Take me home” · “Navigate to Costco”\n"
                + "• “Where did I park?” (saved when your car disconnects)\n"
                + "• “Emergency” or “Help me” · “Call 911”\n"
                + "• “Talk” to go straight to Claude", 14, C_MUTED), 6, 10));
        Switch readSw = new Switch(this);
        readSw.setText("Read new texts out loud while listening");
        readSw.setTextColor(C_TEXT);
        readSw.setTextSize(16);
        readSw.setChecked(Prefs.readTexts(this));
        readSw.setOnCheckedChangeListener((cb, on) -> Prefs.readTexts(this, on));
        cmds.addView(readSw);
        cmds.addView(pad(text("It reads who it's from and what it says, then you can say “reply” to answer.", 13, C_MUTED), 4, 8));
        cmdTv = text("", 13, C_MUTED);
        cmds.addView(cmdTv);
        contactsTv = row(cmds, "Contacts (to find who to text or call)", "Grant", v -> ask(Manifest.permission.READ_CONTACTS));
        smsTv = row(cmds, "Send texts", "Grant", v -> ask(Manifest.permission.SEND_SMS));
        callTv = row(cmds, "Make calls", "Grant", v -> ask(Manifest.permission.CALL_PHONE));
        locTv = row(cmds, "Location (emergency texts, parking spot)", "Grant", v -> requestPermissions(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 31));
        notifAccessTv = row(cmds, "Notification access\n(to read texts out loud)", "Open", v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        cmds.addView(pad(text("After granting Location, stop and start listening once so it takes effect. "
                + "If Notification access is greyed out, use App info → ⋮ → Allow restricted settings, like before.", 13, C_MUTED), 6, 0));

        // ---- emergency card ----
        LinearLayout em = card(root);
        em.addView(heading("Emergency"));
        em.addView(pad(text("Say “Emergency” or “Help me”. It gives you 3 seconds to say “cancel”, then texts these "
                + "people your location, then asks if you want to call 911. Android makes you tap the green "
                + "button for 911 itself, so nobody calls 911 by accident.", 14, C_MUTED), 0, 10));
        nameTv = text("", 15, C_TEXT);
        em.addView(nameTv);
        emergencyTv = text("", 15, C_TEXT);
        emergencyTv.setPadding(0, px(8), 0, px(10));
        em.addView(emergencyTv);
        LinearLayout emRow = new LinearLayout(this);
        Button add = button("Add contact", false);
        add.setOnClickListener(v -> {
            if (Prefs.emergency(this).size() >= 5) { toast("That's the most (5)."); return; }
            try {
                startActivityForResult(new Intent(Intent.ACTION_PICK,
                        android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI), 30);
            } catch (Exception e) { toast("Couldn't open your contacts."); }
        });
        Button clear = button("Clear list", false);
        clear.setOnClickListener(v -> { Prefs.emergency(this, new ArrayList<>()); onUpdate(); });
        emRow.addView(add, half(true));
        emRow.addView(clear, half(false));
        em.addView(emRow);
        Button nameBtn = button("Set your name", false);
        nameBtn.setOnClickListener(v -> askName());
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(50));
        nl.topMargin = px(10);
        em.addView(nameBtn, nl);

        // ---- launch method card ----
        LinearLayout how = card(root);
        how.addView(heading("Open Claude using…"));
        RadioGroup rg = new RadioGroup(this);
        String cur = Prefs.method(this);
        addRadio(rg, Launcher.M_APP, "The Claude app (recommended)", cur);
        addRadio(rg, Launcher.M_ASSIST, "Claude as assistant"
                + tag(Launcher.resolves(this, Launcher.assistIntent())), cur);
        addRadio(rg, Launcher.M_VOICE, "Claude voice command"
                + tag(Launcher.resolves(this, Launcher.voiceIntent())), cur);
        String savedSc = Prefs.shortcut(this);
        for (int i = 0; i < shortcuts.size(); i++) {
            Launcher.Shortcut sc = shortcuts.get(i);
            RadioButton r = radio("Claude shortcut: " + sc.label);
            r.setTag(Launcher.M_SHORTCUT + ":" + i);
            rg.addView(r);
            if (Launcher.M_SHORTCUT.equals(cur) && sc.encode().equals(savedSc)) r.setChecked(true);
        }
        rg.setOnCheckedChangeListener((g, idv) -> {
            RadioButton r = g.findViewById(idv);
            if (r == null || !r.isChecked()) return;
            String t = (String) r.getTag();
            if (t.startsWith(Launcher.M_SHORTCUT + ":")) {
                int idx = Integer.parseInt(t.substring(t.indexOf(':') + 1));
                Prefs.shortcut(this, shortcuts.get(idx).encode());
                Prefs.method(this, Launcher.M_SHORTCUT);
            } else Prefs.method(this, t);
        });
        how.addView(rg);
        TextView howHint = text("Whichever screen this opens is where it looks for the voice button. "
                + "If you change this, Teach it again.", 13, C_MUTED);
        howHint.setPadding(0, px(6), 0, 0);
        how.addView(howHint);

        // ---- options card ----
        LinearLayout opts = card(root);
        Switch chime = new Switch(this);
        chime.setText("Chime and listen again when the voice chat ends");
        chime.setTextColor(C_TEXT);
        chime.setTextSize(16);
        chime.setChecked(Prefs.chime(this));
        chime.setOnCheckedChangeListener((CompoundButton cb, boolean on) -> Prefs.chime(this, on));
        opts.addView(chime);
        TextView chHint = text("You'll hear a double beep when you hang up on Claude. That means it's listening "
                + "for the wake word again.", 13, C_MUTED);
        chHint.setPadding(0, px(4), 0, px(14));
        opts.addView(chHint);
        opts.addView(heading("If no voice chat starts, listen again after"));
        RadioGroup cdg = new RadioGroup(this);
        cdg.setOrientation(RadioGroup.HORIZONTAL);
        int cd = Prefs.cooldown(this);
        int[] vals = {30, 60, 120, 300};
        String[] labels = {"30 s", "1 min", "2 min", "5 min"};
        for (int i = 0; i < vals.length; i++) {
            RadioButton r = radio(labels[i]);
            r.setTag(vals[i]);
            cdg.addView(r);
            if (vals[i] == cd) r.setChecked(true);
        }
        cdg.setOnCheckedChangeListener((g, idv) -> {
            RadioButton r = g.findViewById(idv);
            if (r != null && r.isChecked()) Prefs.cooldown(this, (Integer) r.getTag());
        });
        opts.addView(cdg);
        TextView cdHint = text("It never starts listening while a voice chat is still going. "
                + "“Listen now” on the notification turns it back on early.", 13, C_MUTED);
        cdHint.setPadding(0, px(4), 0, px(10));
        opts.addView(cdHint);
        Switch beep = new Switch(this);
        beep.setText("Beep when it hears me");
        beep.setTextColor(C_TEXT);
        beep.setTextSize(16);
        beep.setChecked(Prefs.beep(this));
        beep.setOnCheckedChangeListener((CompoundButton cb, boolean on) -> Prefs.beep(this, on));
        opts.addView(beep);

        // ---- tips ----
        LinearLayout tips = card(root);
        tips.addView(heading("Driving tips"));
        tips.addView(text("• Start listening before you pull out, then leave the phone on its mount.\n"
                + "• Keep the screen on (for example with Maps open). If the phone is locked, "
                + "Claude can't come up until you unlock it.\n"
                + "• Say the wake word clearly. A short beep means it heard you.\n"
                + "• It keeps a small notification up while listening. Android requires that.", 14, C_MUTED));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.addView(root);
        setContentView(sv);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
    }

    @Override protected void onResume() {
        super.onResume();
        WakeService.listener = this;
        onUpdate();
        if (ClaudeTapper.candidates != null) showPicker();
    }

    @Override protected void onPause() {
        super.onPause();
        if (WakeService.listener == this) WakeService.listener = null;
    }

    @Override
    public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        onUpdate();
        if (rc == 10 && has(Manifest.permission.RECORD_AUDIO)) startService();
        if (rc == 20 && has(Manifest.permission.BLUETOOTH_CONNECT)) pickCar();
    }

    @Override
    public void onUpdate() {
        boolean on = WakeService.running;
        statusTv.setText(on ? WakeService.status : "Not listening");
        statusTv.setTextColor(on ? C_OK : C_TEXT);
        String heard = WakeService.lastHeard;
        String say = "Try saying “" + cap(Prefs.phrase(this)) + "”.";
        heardTv.setText(on ? (heard.isEmpty() ? say : "Last heard: " + heard)
                + (WakeService.triggers > 0 ? "   ·   Fired " + WakeService.triggers + "×" : "")
                : "Tap Start, then say “" + cap(Prefs.phrase(this)) + "”.");
        phraseTv.setText("“" + cap(Prefs.phrase(this)) + "”");
        boolean trained = Prefs.voiceprint(this) != null;
        String when = trained ? android.text.format.DateFormat.getMediumDateFormat(this).format(new java.util.Date(Prefs.voiceAt(this))) : "";
        float sc = WakeService.lastScore;
        voiceTv.setText(!trained ? "Not trained yet. Teach it your voice so passengers, the radio and the TV can't wake it."
                : "Trained on " + when + (Prefs.voiceOnly(this) ? ". Only your voice wakes it." : ". Voice check is off.")
                + (sc >= 0 && Prefs.voiceOnly(this) ? "\nLast wake word sounded " + Math.round(sc * 100) + "% like you (needs "
                + Math.round(VoiceMatch.threshold(this) * 100) + "%)." : ""));
        if (voiceSw.isChecked() != Prefs.voiceOnly(this)) voiceSw.setChecked(Prefs.voiceOnly(this));
        setState(contactsTv, has(Manifest.permission.READ_CONTACTS));
        setState(smsTv, has(Manifest.permission.SEND_SMS));
        setState(callTv, has(Manifest.permission.CALL_PHONE));
        setState(locTv, has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION));
        boolean na = false;
        try {
            na = getSystemService(android.app.NotificationManager.class).isNotificationListenerAccessGranted(
                    new android.content.ComponentName(this, TextReader.class));
        } catch (Exception ignored) { }
        setState(notifAccessTv, na);
        String lc = Assistant.lastCommand;
        cmdTv.setText(lc.isEmpty() ? "" : "Last command: " + lc);
        cmdTv.setVisibility(lc.isEmpty() ? View.GONE : View.VISIBLE);
        String nm = Prefs.myName(this);
        nameTv.setText("Your name in the text: " + (nm.isEmpty() ? "not set (it'll say “I need help”)" : nm));
        List<String[]> ems = Prefs.emergency(this);
        StringBuilder eb = new StringBuilder();
        for (String[] e : ems) eb.append("• ").append(e[0]).append("  ").append(e[1]).append('\n');
        emergencyTv.setText(ems.isEmpty() ? "No emergency contacts yet." : eb.toString().trim());
        String carName = Prefs.carName(this);
        carTv.setText(carName.isEmpty() ? "No car picked yet."
                : "Car: " + carName + (Prefs.carMode(this) ? "  ·  on" : "  ·  off")
                + (Prefs.carMode(this) && !ClaudeTapper.on() ? "\nTurn on the voice starter for this to work." : ""));
        if (carSw.isChecked() != Prefs.carMode(this)) carSw.setChecked(Prefs.carMode(this));
        String res = ClaudeTapper.lastResult;
        resultTv.setText(res.isEmpty() ? "" : "Last wake-up: " + res);
        resultTv.setVisibility(res.isEmpty() ? View.GONE : View.VISIBLE);
        toggle.setText(on ? "Stop listening" : "Start listening");
        setState(micTv, has(Manifest.permission.RECORD_AUDIO));
        setState(notifTv, has(Manifest.permission.POST_NOTIFICATIONS));
        setState(helperTv, ClaudeTapper.on() || ClaudeTapper.enabled(this));
        setState(overlayTv, Settings.canDrawOverlays(this));
        claudeTv.setText(Launcher.claudeInstalled(this)
                ? "Claude app found ✓" : "Claude app not found. Install Claude from the Play Store first.");
        ClaudeTapper.Target t = ClaudeTapper.Target.decode(Prefs.target(this));
        targetTv.setText(!ClaudeTapper.on() ? "Turn on “Voice starter” in Setup first."
                : t == null ? "Voice button: best guess (anything named “voice”)"
                : "Voice button: " + t.describe());
    }

    // ---------- actions ----------

    private static String cap(String p) {
        StringBuilder b = new StringBuilder();
        for (String w : p.split(" ")) {
            if (w.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.toString();
    }

    private LinearLayout.LayoutParams half(boolean left) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(50), 1);
        if (left) lp.rightMargin = px(6); else lp.leftMargin = px(6);
        return lp;
    }

    private void changePhrase() {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setHint("hey jarvis");
        et.setText(Prefs.phrase(this));
        et.setTextColor(C_TEXT);
        et.setSingleLine(true);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(px(20), px(8), px(20), 0);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("New wake word")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> checkAndSet(et.getText().toString()))
                .setNegativeButton("Cancel", null).show();
    }

    /** The offline model only knows certain words, so check each one first. */
    private void checkAndSet(String raw) {
        String p = raw.toLowerCase().replaceAll("[^a-z' ]", " ").replaceAll("\\s+", " ").trim();
        String[] words = p.isEmpty() ? new String[0] : p.split(" ");
        if (words.length < 1 || words.length > 4) {
            toast("Use one to four words.");
            return;
        }
        new Thread(() -> {
            Set<String> v = loadVocab();
            List<String> unknown = new ArrayList<>();
            for (String w : words) if (!v.contains(w)) unknown.add(w);
            runOnUiThread(() -> {
                if (!unknown.isEmpty()) {
                    new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("It doesn't know that word")
                            .setMessage("The offline voice model doesn't know: " + String.join(", ", unknown)
                                    + ". Try a different word or spelling.")
                            .setPositiveButton("OK", null).show();
                    return;
                }
                setPhrase(p);
                if (words.length == 1)
                    toast("Saved. One word can go off by accident; two words are safer.");
            });
        }).start();
    }

    private Set<String> loadVocab() {
        if (vocab != null) return vocab;
        Set<String> s = new HashSet<>(160000);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(getAssets().open("vocab.txt")))) {
            String w;
            while ((w = br.readLine()) != null) s.add(w);
        } catch (Exception ignored) { }
        vocab = s;
        return s;
    }

    private void reloadListener() {
        if (WakeService.running)
            startService(new Intent(this, WakeService.class).setAction(WakeService.ACTION_RELOAD));
    }

    private void setPhrase(String p) {
        Prefs.phrase(this, p);
        if (WakeService.running)
            startService(new Intent(this, WakeService.class).setAction(WakeService.ACTION_RELOAD));
        onUpdate();
        toast("Wake word: “" + cap(p) + "”");
    }

    private void pickCar() {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 20);
            return;
        }
        List<BluetoothDevice> devs = new ArrayList<>();
        try {
            BluetoothAdapter ad = getSystemService(BluetoothManager.class).getAdapter();
            if (ad != null) devs.addAll(ad.getBondedDevices());
        } catch (SecurityException ignored) { }
        if (devs.isEmpty()) {
            toast("No paired Bluetooth devices found. Pair your phone with your car first.");
            return;
        }
        String[] names = new String[devs.size()];
        for (int i = 0; i < names.length; i++) {
            String n = null;
            try { n = devs.get(i).getName(); } catch (SecurityException ignored) { }
            names[i] = n == null ? devs.get(i).getAddress() : n;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Which one is your car?")
                .setItems(names, (d, i) -> {
                    Prefs.car(this, devs.get(i).getAddress(), names[i]);
                    Prefs.carMode(this, true);
                    onUpdate();
                    toast("Car mode on for " + names[i] + ".");
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void ask(String perm) { requestPermissions(new String[]{perm}, 32); }

    private View pad(TextView t, int top, int bottom) { t.setPadding(0, px(top), 0, px(bottom)); return t; }

    private void askName() {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        et.setText(Prefs.myName(this));
        et.setHint("Dean");
        et.setTextColor(C_TEXT);
        et.setSingleLine(true);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(px(20), px(8), px(20), 0);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Your name for emergency texts")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> { Prefs.myName(this, et.getText().toString().trim()); onUpdate(); })
                .setNegativeButton("Cancel", null).show();
    }

    @Override
    protected void onActivityResult(int rc, int res, Intent data) {
        super.onActivityResult(rc, res, data);
        if (rc != 30 || res != RESULT_OK || data == null || data.getData() == null) return;
        String[] proj = {android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER};
        try (android.database.Cursor c = getContentResolver().query(data.getData(), proj, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                List<String[]> list = Prefs.emergency(this);
                list.add(new String[]{c.getString(0), c.getString(1)});
                Prefs.emergency(this, list);
                onUpdate();
            }
        } catch (Exception e) { toast("Couldn't read that contact."); }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void testNow() {
        ClaudeTapper t = ClaudeTapper.instance;
        if (t != null && Prefs.autoVoice(this)) { t.startVoice(Prefs.method(this)); return; }
        String err = Launcher.launch(this, Prefs.method(this));
        if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
        else if (t == null) Toast.makeText(this,
                "Opened Claude. Turn on the voice starter so it presses the voice button too.", Toast.LENGTH_LONG).show();
    }

    private void showPicker() {
        List<ClaudeTapper.Target> list = ClaudeTapper.candidates;
        ClaudeTapper.candidates = null;
        if (list == null) return;
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        if (list.isEmpty()) {
            b.setTitle("Couldn't see Claude's buttons")
                    .setMessage("Make sure Claude opened on a chat screen (with the message box showing), "
                            + "then tap Teach it again.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        String[] items = new String[list.size()];
        for (int i = 0; i < items.length; i++) items[i] = list.get(i).describe();
        b.setTitle("Which one is the voice mode button?")
                .setItems(items, (d, i) -> {
                    Prefs.target(this, list.get(i).encode());
                    onUpdate();
                    Toast.makeText(this, "Saved. Tap “Test it now” to try it.", Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void needHelper() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Turn on the voice starter")
                .setMessage("In the next screen, find “Maximus voice starter” (it may be under "
                        + "“Downloaded apps”) and switch it on.")
                .setPositiveButton("Open settings", (d, w) ->
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .setNegativeButton("Cancel", null).show();
    }

    private void openAppInfo() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }

    private void toggle() {
        if (WakeService.running) {
            startService(new Intent(this, WakeService.class).setAction(WakeService.ACTION_STOP));
            WakeService.running = false;
            onUpdate();
            return;
        }
        if (!has(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.POST_NOTIFICATIONS}, 10);
            return;
        }
        startService();
    }

    private void startService() {
        startForegroundService(new Intent(this, WakeService.class));
        if (!ClaudeTapper.on() && !Settings.canDrawOverlays(this))
            Toast.makeText(this, "Tip: turn on the voice starter so Claude opens by itself.",
                    Toast.LENGTH_LONG).show();
    }

    // ---------- tiny UI kit ----------

    private boolean has(String perm) { return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED; }
    private int px(int v) { return (int) (v * dp + 0.5f); }
    private static String tag(boolean ok) { return ok ? "" : "  (not offered, will just open Claude)"; }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private TextView heading(String s) {
        TextView t = text(s, 17, C_TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(0, 0, 0, px(8));
        return t;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(16), px(16), px(16), px(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(C_CARD);
        bg.setCornerRadius(px(18));
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(12);
        parent.addView(c, lp);
        return c;
    }

    private Button button(String s, boolean primary) {
        Button bt = new Button(this);
        bt.setText(s);
        bt.setAllCaps(false);
        bt.setTextSize(17);
        bt.setTextColor(primary ? 0xFF14110F : C_TEXT);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(primary ? C_ACCENT : 0x00000000);
        bg.setStroke(primary ? 0 : px(1), C_ACCENT);
        bg.setCornerRadius(px(28));
        bt.setBackground(bg);
        return bt;
    }

    private TextView row(LinearLayout parent, String label, String action, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, px(6), 0, px(6));
        TextView t = text(label, 15, C_TEXT);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button bt = button(action, false);
        bt.setTextSize(14);
        bt.setOnClickListener(l);
        r.addView(bt, new LinearLayout.LayoutParams(px(92), px(42)));
        parent.addView(r);
        t.setTag(new Object[]{bt, action});
        return t;
    }

    private void setState(TextView label, boolean ok) {
        if (label == null || !(label.getTag() instanceof Object[])) return;
        Object[] tag = (Object[]) label.getTag();
        Button bt = (Button) tag[0];
        bt.setText(ok ? "✓" : (String) tag[1]);
        bt.setTextColor(ok ? C_OK : C_TEXT);
        bt.setEnabled(!ok);
    }

    private RadioButton radio(String s) {
        RadioButton r = new RadioButton(this);
        r.setText(s);
        r.setTextColor(C_TEXT);
        r.setTextSize(15);
        r.setButtonTintList(android.content.res.ColorStateList.valueOf(C_ACCENT));
        r.setId(View.generateViewId());
        r.setPadding(px(4), px(6), px(8), px(6));
        return r;
    }

    private void addRadio(RadioGroup g, String id, String label, String cur) {
        RadioButton r = radio(label);
        r.setTag(id);
        g.addView(r);
        if (id.equals(cur)) r.setChecked(true);
    }
}
