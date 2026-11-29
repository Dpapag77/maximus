package com.dean.heyclaude;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.net.Uri;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

/** Works out how to bring Claude up, and does it. */
final class Launcher {
    static final String CLAUDE = "com.anthropic.claude";
    static final String M_ASSIST = "assist";
    static final String M_VOICE = "voice";
    static final String M_APP = "app";
    static final String M_SHORTCUT = "shortcut";
    private static final String NS = "http://schemas.android.com/apk/res/android";

    /** A static shortcut Claude publishes on its launcher icon (long-press menu). */
    static final class Shortcut {
        String label, action, pkg, cls, data;
        String encode() { return n(label) + "\u0001" + n(action) + "\u0001" + n(pkg) + "\u0001" + n(cls) + "\u0001" + n(data); }
        static Shortcut decode(String s) {
            String[] a = s.split("\u0001", -1);
            if (a.length < 5) return null;
            Shortcut sc = new Shortcut();
            sc.label = e(a[0]); sc.action = e(a[1]); sc.pkg = e(a[2]); sc.cls = e(a[3]); sc.data = e(a[4]);
            return sc;
        }
        Intent intent() {
            Intent i = new Intent(action == null ? Intent.ACTION_VIEW : action);
            if (cls != null) i.setComponent(new ComponentName(pkg == null ? CLAUDE : pkg, cls));
            else i.setPackage(pkg == null ? CLAUDE : pkg);
            if (data != null) i.setData(Uri.parse(data));
            return i;
        }
        private static String n(String s) { return s == null ? "" : s; }
        private static String e(String s) { return s.isEmpty() ? null : s; }
    }

    static boolean claudeInstalled(Context c) {
        try { c.getPackageManager().getPackageInfo(CLAUDE, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    static Intent assistIntent() { return new Intent(Intent.ACTION_ASSIST).setPackage(CLAUDE); }
    static Intent voiceIntent() { return new Intent(Intent.ACTION_VOICE_COMMAND).setPackage(CLAUDE); }

    static boolean resolves(Context c, Intent i) {
        return i != null && c.getPackageManager().resolveActivity(i, 0) != null;
    }

    /** Builds the intent for the chosen method, falling back to simply opening Claude. */
    static Intent intentFor(Context c, String method) {
        Intent i = null;
        if (M_ASSIST.equals(method)) i = assistIntent();
        else if (M_VOICE.equals(method)) i = voiceIntent();
        else if (M_SHORTCUT.equals(method)) {
            Shortcut sc = Shortcut.decode(Prefs.shortcut(c));
            if (sc != null) i = sc.intent();
        }
        if (!resolves(c, i)) i = c.getPackageManager().getLaunchIntentForPackage(CLAUDE);
        if (i != null) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    /** Returns null on success, or a short reason it failed. */
    static String launch(Context c, String method) {
        Intent i = intentFor(c, method);
        if (i == null) return "Claude app not found";
        try {
            c.startActivity(i);
            return null;
        } catch (SecurityException ex) {
            Intent app = c.getPackageManager().getLaunchIntentForPackage(CLAUDE);
            if (app == null) return "Blocked by Claude";
            app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { c.startActivity(app); return null; }
            catch (Exception e2) { return e2.getClass().getSimpleName(); }
        } catch (Exception ex) {
            return ex.getClass().getSimpleName() + ": " + ex.getMessage();
        }
    }

    /** Reads the static shortcuts out of Claude's own app resources. */
    static List<Shortcut> claudeShortcuts(Context c) {
        List<Shortcut> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        try {
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(CLAUDE);
            List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
            Resources res = pm.getResourcesForApplication(CLAUDE);
            for (ResolveInfo ri : ris) {
                ActivityInfo ai = pm.getActivityInfo(
                        new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name),
                        PackageManager.GET_META_DATA);
                Bundle md = ai.metaData;
                if (md == null) continue;
                int xmlId = md.getInt("android.app.shortcuts", 0);
                if (xmlId == 0) continue;
                parse(res, xmlId, out);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static void parse(Resources res, int xmlId, List<Shortcut> out) throws Exception {
        XmlResourceParser x = res.getXml(xmlId);
        Shortcut cur = null;
        int ev;
        while ((ev = x.next()) != XmlResourceParser.END_DOCUMENT) {
            if (ev == XmlResourceParser.START_TAG) {
                if ("shortcut".equals(x.getName())) {
                    cur = new Shortcut();
                    cur.label = str(res, x, "shortcutShortLabel");
                    if (cur.label == null) cur.label = str(res, x, "shortcutId");
                } else if ("intent".equals(x.getName()) && cur != null && cur.action == null && cur.cls == null) {
                    cur.action = str(res, x, "action");
                    cur.pkg = str(res, x, "targetPackage");
                    cur.cls = str(res, x, "targetClass");
                    cur.data = str(res, x, "data");
                }
            } else if (ev == XmlResourceParser.END_TAG && "shortcut".equals(x.getName())) {
                if (cur != null && (cur.action != null || cur.cls != null)) out.add(cur);
                cur = null;
            }
        }
        x.close();
    }

    private static String str(Resources res, XmlResourceParser x, String attr) {
        int id = x.getAttributeResourceValue(NS, attr, 0);
        if (id != 0) {
            try { return res.getString(id); } catch (Exception ignored) { }
        }
        return x.getAttributeValue(NS, attr);
    }
}
