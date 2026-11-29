package com.dean.heyclaude;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns what you said after the wake word into a phone command. Plain Java, no Android. */
final class CommandParser {
    enum Type { NONE, EMERGENCY, CALL_911, TEXT, CALL, NAVIGATE, OPEN, PLAY_QUERY, PLAY, PAUSE, NEXT, PREV, VOL_UP, VOL_DOWN, CLAUDE, PARKED }

    static final class Cmd {
        Type type = Type.NONE;
        String rest;   // who + message, who to call, where to go, app name, or what to play
        String app;    // "youtube music" / "spotify" for PLAY_QUERY when you said "on ..."
        @Override public String toString() { return type + "|" + rest + "|" + app; }
    }

    private static Pattern p(String re) { return Pattern.compile(re); }

    private static final Pattern EMERGENCY = p("\\b(emergency|i need help|help me|call (an )?ambulance|call the police|i've been in (a|an) (accident|crash)|i had (a|an) (accident|crash))\\b");
    private static final Pattern NINE11 = p("^(call|dial|phone) (911|9 1 1|nine one one)$");
    private static final Pattern TEXT = p("^(?:send (?:a )?(?:text|message|text message) to|send (?:a )?(?:text|message) for|text message|text|message|msg) (.+)$");
    private static final Pattern CALL = p("^(?:call|phone|dial|ring|give) (.+?)(?: a call| a ring)?$");
    private static final Pattern NAV = p("^(?:navigate to|navigate|directions to|get directions to|give me directions to|take me to|take me|drive me to|drive to|go to|how do i get to|get me to|head to) (.+)$");
    private static final Pattern PLAY_Q = p("^(?:play|put on|listen to) (.+?)(?: on (youtube music|yt music|spotify|youtube))?$");
    private static final Pattern OPEN = p("^(?:open up|open|launch|start|pull up|bring up|go to app) (.+)$");
    private static final Pattern PAUSE = p("^(pause|stop|stop it|pause it|pause (the )?(music|song)|stop (the )?(music|song)|mute (the )?music)$");
    private static final Pattern PLAY = p("^(play|resume|continue|unpause|play (the )?music|resume (the )?music|start (the )?music|keep playing|play some music|play music)$");
    private static final Pattern NEXT = p("^(next|skip|skip it|skip this|next (song|track)|skip (this |the )?(song|track)|play the next (song|track))$");
    private static final Pattern PREV = p("^(previous|go back|back|last (song|track)|previous (song|track)|play the (last|previous) (song|track)|play that again)$");
    private static final Pattern UP = p("^(louder|turn it up|volume up|turn up( the)?( music| volume)?|turn the (music|volume) up|raise the volume|crank it( up)?)$");
    private static final Pattern DOWN = p("^(quieter|softer|turn it down|volume down|turn down( the)?( music| volume)?|turn the (music|volume) down|lower the volume)$");
    private static final Pattern PARKED = p("\\b(where did i park|where('s| is) my car|find my car|where i parked|where my car is)\\b");
    private static final Pattern CLAUDE = p("^(talk|let's talk|chat|i want to talk|open claude|talk to claude|voice mode|claude)$");

    static String normalize(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(Locale.US)
                .replaceAll("[^a-z0-9' ]", " ")
                .replaceAll("\\s+", " ").trim();
        // Drop a wake word that slipped into the command, and polite padding.
        t = t.replaceFirst("^(hey|hi|okay|ok|they) claude ", "");
        t = t.replaceFirst("^(um |uh |so |okay |ok |hey )+", "");
        t = t.replaceFirst("^(can you |could you |would you |will you |please |i want you to |i'd like you to |i want to |go ahead and )+", "");
        t = t.replaceFirst("( for me)?( please)?$", "").trim();
        return t;
    }

    static Cmd parse(String said) {
        Cmd c = new Cmd();
        String t = normalize(said);
        if (t.isEmpty()) return c;
        Matcher m;
        if (NINE11.matcher(t).matches()) { c.type = Type.CALL_911; return c; }
        if (EMERGENCY.matcher(t).find()) { c.type = Type.EMERGENCY; return c; }
        if (CLAUDE.matcher(t).matches()) { c.type = Type.CLAUDE; return c; }
        if (PARKED.matcher(t).find()) { c.type = Type.PARKED; return c; }
        if (PAUSE.matcher(t).matches()) { c.type = Type.PAUSE; return c; }
        if (PLAY.matcher(t).matches()) { c.type = Type.PLAY; return c; }
        if (NEXT.matcher(t).matches()) { c.type = Type.NEXT; return c; }
        if (PREV.matcher(t).matches()) { c.type = Type.PREV; return c; }
        if (UP.matcher(t).matches()) { c.type = Type.VOL_UP; return c; }
        if (DOWN.matcher(t).matches()) { c.type = Type.VOL_DOWN; return c; }
        if ((m = TEXT.matcher(t)).matches()) { c.type = Type.TEXT; c.rest = m.group(1); return c; }
        if ((m = NAV.matcher(t)).matches()) { c.type = Type.NAVIGATE; c.rest = m.group(1); return c; }
        if ((m = OPEN.matcher(t)).matches()) { c.type = Type.OPEN; c.rest = m.group(1); return c; }
        if ((m = PLAY_Q.matcher(t)).matches()) {
            String what = m.group(1), on = m.group(2);
            // "play youtube music" / "play spotify" means open that app and play.
            if (on == null && isMusicApp(what)) { c.type = Type.PLAY; c.app = musicApp(what); return c; }
            c.type = Type.PLAY_QUERY;
            c.rest = what;
            c.app = on == null ? null : musicApp(on);
            return c;
        }
        if ((m = CALL.matcher(t)).matches()) { c.type = Type.CALL; c.rest = m.group(1); return c; }
        return c;
    }

    static boolean isMusicApp(String s) {
        return s.matches("(some )?(youtube music|yt music|spotify|music on youtube)");
    }

    static String musicApp(String s) {
        return s.contains("spotify") ? "spotify" : s.contains("music") ? "youtube music" : s.contains("youtube") ? "youtube" : s;
    }

    static boolean isYes(String said) {
        String t = normalize(said);
        if (t.matches(".*\\b(no|nope|don't|do not|cancel|stop|never mind|nevermind|wait|hold on)\\b.*")) return false;
        return t.matches(".*\\b(yes|yeah|yep|yup|ya|sure|send|send it|do it|okay|ok|correct|go ahead|call|go|right|affirmative|please)\\b.*");
    }

    static boolean isCancel(String said) {
        return normalize(said).matches(".*\\b(cancel|stop|no|nope|don't|never mind|nevermind|false alarm|i'm okay|i'm ok|i'm fine)\\b.*");
    }

    // ---------- contacts ----------

    static final class Match {
        int index;      // which contact
        String body;    // the words after the name (the message)
    }

    /**
     * Finds who you meant at the start of "mom i'm on my way". Tries the longest run of
     * words first, against full names and then first names. Returns null if nobody fits.
     */
    static Match matchContact(String rest, List<String> names) {
        String[] w = rest.split(" ");
        for (int n = Math.min(4, w.length); n >= 1; n--) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < n; i++) { if (i > 0) b.append(' '); b.append(w[i]); }
            String cand = b.toString();
            String candNoS = cand.endsWith("'s") ? cand.substring(0, cand.length() - 2) : cand;
            int hit = -1, firstHit = -1, firstHits = 0;
            for (int i = 0; i < names.size(); i++) {
                String nm = normName(names.get(i));
                if (nm.equals(cand) || nm.equals(candNoS)) { hit = i; break; }
                String first = nm.contains(" ") ? nm.substring(0, nm.indexOf(' ')) : nm;
                if (first.equals(cand) || first.equals(candNoS)) { if (firstHit < 0) firstHit = i; firstHits++; }
            }
            if (hit < 0 && firstHits >= 1) hit = firstHit;
            if (hit >= 0) {
                Match m = new Match();
                m.index = hit;
                StringBuilder body = new StringBuilder();
                for (int i = n; i < w.length; i++) { if (body.length() > 0) body.append(' '); body.append(w[i]); }
                m.body = body.toString().replaceFirst("^(saying|that says|that|say|and say|telling (him|her|them)|to say|message) ", "")
                        .replaceFirst("^(saying|that|say)$", "").trim();
                return m;
            }
        }
        return null;
    }

    static String normName(String n) {
        return n == null ? "" : n.toLowerCase(Locale.US).replaceAll("[^a-z0-9' ]", " ").replaceAll("\\s+", " ").trim();
    }

    /** Spoken digits for a number you said instead of a name ("call 916 555 1234"). */
    static String digits(String s) {
        String d = s.replaceAll("[^0-9]", "");
        return d.length() >= 3 && s.replaceAll("[0-9 ]", "").isEmpty() ? d : null;
    }
}
