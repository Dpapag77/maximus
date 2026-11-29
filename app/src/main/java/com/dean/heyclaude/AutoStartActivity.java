package com.dean.heyclaude;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/** Invisible screen that starts listening when the car connects, then closes itself. */
public class AutoStartActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        if (!WakeService.running && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            try { startForegroundService(new Intent(this, WakeService.class)); } catch (Exception ignored) { }
        }
        // Stay "on screen" long enough for Android to allow the mic, then go.
        new Handler(Looper.getMainLooper()).postDelayed(this::finish, 2000);
    }
}
