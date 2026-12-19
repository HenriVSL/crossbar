package org.crossbar.launcher;

import android.app.KeyguardManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

/**
 * Tiny always-on service in the launcher process. Holds the keyguard disabled so waking
 * the phone by opening the slide goes straight back to the launcher/game (the stock lock
 * screen needs touch, which is broken on this device). Gingerbread has no system setting
 * for this; the lock is released automatically if the process dies, so the service is sticky.
 */
public class SystemService extends Service {
    private KeyguardManager.KeyguardLock lock;

    public static void start(Context c) {
        c.startService(new Intent(c, SystemService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        lock = km.newKeyguardLock("crossbar");
        lock.disableKeyguard();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public void onDestroy() {
        if (lock != null) lock.reenableKeyguard();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    /** Starts the service at boot, before the user ever sees the lock screen. */
    public static class BootReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) { start(c); }
    }
}
