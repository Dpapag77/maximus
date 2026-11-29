package com.dean.heyclaude;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Unpacks the bundled voice models into app storage once (Vosk needs real files). */
final class Models {
    static final String SPEECH = "model", SPEECH_VERSION = "small-en-us-0.15";
    static final String SPEAKER = "spk", SPEAKER_VERSION = "spk-0.4";

    /** Call off the main thread: the first time copies tens of MB. */
    static synchronized File ensure(Context c, String asset, String version) throws Exception {
        File dir = new File(c.getFilesDir(), asset);
        File marker = new File(dir, ".version");
        if (!marker.exists() || !version.equals(read(marker))) {
            deleteTree(dir);
            copyAssets(c.getAssets(), asset, dir);
            try (OutputStream o = new FileOutputStream(marker)) { o.write(version.getBytes()); }
        }
        return dir;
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
        try (InputStream in = new FileInputStream(f)) { return new String(in.readAllBytes()); }
        catch (Exception e) { return ""; }
    }
}
