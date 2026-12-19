package org.crossbar.launcher;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.view.KeyEvent;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** XMB home screen. Button-only input; see NOTES.md for the key mapping. */
public class HomeActivity extends Activity implements XmbView.Host {
    static final int A_GAME = 1, A_APP = 2;
    private static final int M_PLAY = 1, M_FRESH = 2, M_DEL_RESUME = 3, M_DEL_SAVE = 4, M_DEL_SAVE_OK = 5,
            M_APP_OPEN = 10, M_APP_INFO = 11, M_APP_UNINSTALL = 12, M_CANCEL = 99;
    private static final int REPEAT_DELAY = 280, REPEAT_RATE = 55;
    private static final String HOME_PREFS = "home";
    private static final String[] DAYS = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
    private static final String[] MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    private XmbView xmb;
    private XmbSettings settings;
    private final RomLibrary[] libs = new RomLibrary[Config.SYSTEMS.length];
    private final XmbItem.Column[] sysCols = new XmbItem.Column[Config.SYSTEMS.length];
    private XmbItem.Column apps;
    private boolean appsDirty = true, appsLoading;
    private int appsSel = -1;
    private final Handler handler = new Handler();
    private final Calendar cal = Calendar.getInstance();

    // ------------------------------------------------------------ lifecycle

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        SystemService.start(this);
        getWindow().setFormat(PixelFormat.RGB_565);
        xmb = new XmbView(this, this);
        settings = new XmbSettings(this, xmb);
        xmb.cols.add(settings.column);
        int[] glyph = {XmbGlyphs.NES, XmbGlyphs.SNES, XmbGlyphs.GBA};
        for (int i = 0; i < libs.length; i++) {
            Config.Sys s = Config.SYSTEMS[i];
            libs[i] = new RomLibrary(s);
            sysCols[i] = new XmbItem.Column(s.id, s.name, i < glyph.length ? glyph[i] : XmbGlyphs.CART);
            sysCols[i].items = libs[i].scan();
            xmb.cols.add(sysCols[i]);
        }
        apps = new XmbItem.Column("apps", "Apps", XmbGlyphs.APPS);
        apps.items.add(new XmbItem(XmbGlyphs.INFO, 0, "Loading…", null, null));
        xmb.cols.add(apps);
        xmb.setTheme(XmbSettings.themePref(this));

        SharedPreferences hp = getSharedPreferences(HOME_PREFS, MODE_PRIVATE);
        appsSel = hp.getInt("sel_apps", 0);   // applied once the app list has loaded
        for (XmbItem.Column k : xmb.cols) k.sel = Math.max(0, Math.min(hp.getInt("sel_" + k.id, 0), k.items.size() - 1));
        int c = hp.getInt("col", 1);
        xmb.select(c, xmb.cols.get(Math.max(0, Math.min(c, xmb.cols.size() - 1))).sel);
        setContentView(xmb);

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addDataScheme("package");
        registerReceiver(packages, pf);
    }

    @Override protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.RSSI_CHANGED_ACTION);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        Intent batt = registerReceiver(status, f);
        if (batt != null) settings.setBattery(batt);
        updateClock();
        settings.syncWindowBrightness();
        settings.refreshAll();
        xmb.setTheme(XmbSettings.themePref(this));
        rescanRoms();
        if (appsDirty) loadApps();
        handler.postDelayed(cpuTick, 2000);
    }

    /** Refresh the "CPU now" row every 2 s, only while home is resumed and the Settings column is shown. */
    private final Runnable cpuTick = new Runnable() {
        @Override public void run() {
            if (xmb.col() == 0 && settings.tickCpu()) xmb.invalidate();
            handler.postDelayed(this, 2000);
        }
    };

    @Override protected void onPause() {
        super.onPause();
        unregisterReceiver(status);
        handler.removeCallbacks(cpuTick);
        stopRepeat();
        xmb.closeMenu();
        SharedPreferences.Editor e = getSharedPreferences(HOME_PREFS, MODE_PRIVATE).edit();
        e.putInt("col", xmb.col());
        for (XmbItem.Column k : xmb.cols) e.putInt("sel_" + k.id, k.sel);
        e.commit();
    }

    @Override protected void onDestroy() {
        unregisterReceiver(packages);
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        xmb.closeMenu();   // Home pressed while home
    }

    @Override public void onBackPressed() { /* home never leaves */ }

    private final BroadcastReceiver status = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(a)) settings.setBattery(i);
            else if (a.startsWith("android.net.wifi")) settings.refreshWifi();
            else if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(a)) settings.refreshBt();
            else {
                updateClock();
                settings.refreshStorage();
            }
            xmb.invalidate();
        }
    };

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            appsDirty = true;
            if (hasWindowFocus()) loadApps();
        }
    };

    private void updateClock() {
        cal.setTimeInMillis(System.currentTimeMillis());
        int h = cal.get(Calendar.HOUR_OF_DAY), m = cal.get(Calendar.MINUTE);
        xmb.setStatus((h < 10 ? "0" : "") + h + ":" + (m < 10 ? "0" : "") + m,
                DAYS[cal.get(Calendar.DAY_OF_WEEK) - 1] + " " + cal.get(Calendar.DAY_OF_MONTH) + " " + MONTHS[cal.get(Calendar.MONTH)]);
    }

    // ------------------------------------------------------------ content

    private void rescanRoms() {
        for (int i = 0; i < libs.length; i++) {
            XmbItem.Column k = sysCols[i];
            if (libs[i].dirsChanged()) {
                XmbItem cur = k.current();
                Object keep = cur != null ? cur.data : null;
                k.items = libs[i].scan();
                if (keep != null) for (int j = 0; j < k.items.size(); j++) if (keep.equals(k.items.get(j).data)) k.sel = j;
                xmb.itemsChanged(k);
            } else if (libs[i].statesChanged()) {
                for (XmbItem it : k.items) RomLibrary.refreshSub(it);
                xmb.invalidate();
            }
        }
    }

    /** Launchable apps, labels only. PackageManager label loading is slow-ish: done off the UI thread. */
    private void loadApps() {
        if (appsLoading) return;
        appsLoading = true;
        appsDirty = false;
        final PackageManager pm = getPackageManager();
        new Thread("apps") {
            @Override public void run() {
                Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> ris = pm.queryIntentActivities(q, 0);
                final ArrayList<XmbItem> list = new ArrayList<XmbItem>();
                for (ResolveInfo ri : ris) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.startsWith(Config.PACKAGE)) continue;
                    CharSequence l = ri.loadLabel(pm);
                    String label = l != null ? l.toString().trim() : pkg;
                    XmbItem it = new XmbItem(XmbGlyphs.TILE, A_APP, label, null,
                            new ComponentName(pkg, ri.activityInfo.name));
                    it.letter = label.length() > 0 ? label.substring(0, 1).toUpperCase(Locale.US) : "?";
                    list.add(it);
                }
                Collections.sort(list, new Comparator<XmbItem>() {
                    @Override public int compare(XmbItem a, XmbItem b) { return a.label.compareToIgnoreCase(b.label); }
                });
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        appsLoading = false;
                        XmbItem cur = apps.current();
                        Object keep = cur != null ? cur.data : null;
                        int sel = appsSel >= 0 ? appsSel : apps.sel;
                        appsSel = -1;
                        apps.items = list;
                        if (keep != null) for (int j = 0; j < list.size(); j++) if (keep.equals(list.get(j).data)) sel = j;
                        apps.sel = sel;
                        xmb.itemsChanged(apps);
                    }
                });
            }
        }.start();
    }

    // ------------------------------------------------------------ input

    private int repeatKey;
    private final Runnable repeater = new Runnable() {
        @Override public void run() {
            press(repeatKey, false);
            handler.postDelayed(this, REPEAT_RATE);
        }
    };

    private void stopRepeat() {
        handler.removeCallbacks(repeater);
        repeatKey = 0;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN) {
            boolean r = super.dispatchKeyEvent(e);
            if (e.getAction() == KeyEvent.ACTION_UP) { settings.refreshVolume(); xmb.invalidate(); }
            return r;
        }
        int b = Config.button(e);   // scancode based: immune to the display rotating D-pad keycodes
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() > 0) return true;   // own, faster repeat below
            stopRepeat();
            if (press(b, true) && repeats(b)) {
                repeatKey = b;
                handler.postDelayed(repeater, REPEAT_DELAY);
            }
        } else if (e.getAction() == KeyEvent.ACTION_UP && b == repeatKey) {
            stopRepeat();
        }
        return true;   // home consumes everything else (Back never leaves)
    }

    private static boolean repeats(int b) {
        return b == Config.BTN_UP || b == Config.BTN_DOWN || b == Config.BTN_LEFT || b == Config.BTN_RIGHT
                || b == Config.BTN_L || b == Config.BTN_R;
    }

    /** Returns true if the button did something (used to decide on auto-repeat). */
    private boolean press(int b, boolean first) {
        if (xmb.menuShown()) {
            switch (b) {
                case Config.BTN_UP: xmb.menuMove(-1); return true;
                case Config.BTN_DOWN: xmb.menuMove(1); return true;
                case Config.BTN_CROSS: case Config.BTN_START:
                    if (first) xmb.menuChoose(); return false;
                case Config.BTN_CIRCLE: case Config.BTN_BACK: case Config.BTN_TRIANGLE: case Config.BTN_MENU:
                case Config.BTN_LEFT:
                    xmb.closeMenu(); return false;
            }
            return false;
        }
        XmbItem cur = xmb.current();
        switch (b) {
            case Config.BTN_LEFT: case Config.BTN_RIGHT: {
                int d = b == Config.BTN_LEFT ? -1 : 1;
                if (cur != null && cur.adjustable && xmb.col() == 0) return settings.adjust(cur, d);
                return xmb.moveCol(d);
            }
            case Config.BTN_UP: return xmb.moveItem(-1);
            case Config.BTN_DOWN: return xmb.moveItem(1);
            case Config.BTN_L: return xmb.moveItem(-5);
            case Config.BTN_R: return xmb.moveItem(5);
            case Config.BTN_CROSS: case Config.BTN_START:
                if (cur != null) activate(cur);
                return false;
            case Config.BTN_TRIANGLE: case Config.BTN_MENU:
                if (cur != null) options(cur);
                return false;
        }
        return false;   // Circle / Back with nothing open: home stays
    }

    private void activate(XmbItem it) {
        if (it.action == A_GAME) launchGame(it, false);
        else if (it.action == A_APP) launchApp((ComponentName) it.data);
        else if (it.action >= XmbSettings.S_WIFI) settings.activate(it);
    }

    private void options(XmbItem it) {
        if (it.action == A_GAME) {
            String rom = (String) it.data;
            ArrayList<String> l = new ArrayList<String>();
            ArrayList<Integer> a = new ArrayList<Integer>();
            boolean resume = Config.autoStateFile(rom).exists();
            l.add(resume ? "Resume" : "Play"); a.add(M_PLAY);
            if (resume) { l.add("Start fresh"); a.add(M_FRESH); l.add("Delete resume point"); a.add(M_DEL_RESUME); }
            if (Config.sramFile(rom).exists()) { l.add("Delete save data"); a.add(M_DEL_SAVE); }
            showMenu(it.label, l, a, it);
        } else if (it.action == A_APP) {
            xmb.showMenu(it.label, new String[] {"Open", "App info", "Uninstall"},
                    new int[] {M_APP_OPEN, M_APP_INFO, M_APP_UNINSTALL}, it, 0);
        }
    }

    private void showMenu(String title, ArrayList<String> labels, ArrayList<Integer> actions, XmbItem target) {
        int[] a = new int[actions.size()];
        for (int i = 0; i < a.length; i++) a[i] = actions.get(i);
        xmb.showMenu(title, labels.toArray(new String[0]), a, target, 0);
    }

    @Override public void onMenuChoice(int action, XmbItem it) {
        String rom = it != null && it.action == A_GAME ? (String) it.data : null;
        switch (action) {
            case M_PLAY: launchGame(it, false); break;
            case M_FRESH: launchGame(it, true); break;
            case M_DEL_RESUME:
                Config.autoStateFile(rom).delete();
                RomLibrary.refreshSub(it);
                xmb.flash("Resume point deleted");
                break;
            case M_DEL_SAVE:
                xmb.showMenu("Delete the save data of " + it.label + "?", new String[] {"Cancel", "Delete"},
                        new int[] {M_CANCEL, M_DEL_SAVE_OK}, it, 0);
                break;
            case M_DEL_SAVE_OK:
                xmb.flash(Config.sramFile(rom).delete() ? "Save data deleted" : "Could not delete save data");
                break;
            case M_APP_OPEN: launchApp((ComponentName) it.data); break;
            case M_APP_INFO:
                start(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS",
                        Uri.fromParts("package", ((ComponentName) it.data).getPackageName(), null)));
                break;
            case M_APP_UNINSTALL:
                start(new Intent(Intent.ACTION_DELETE,
                        Uri.fromParts("package", ((ComponentName) it.data).getPackageName(), null)));
                break;
            default: settings.onMenu(action);
        }
    }

    private void launchGame(XmbItem it, boolean fresh) {
        String rom = (String) it.data;
        if (!new File(rom).exists()) { xmb.flash("File not found"); return; }
        Config.ensureDirs();
        Intent i = new Intent(this, EmuActivity.class);
        i.putExtra(Config.EXTRA_SYSTEM, sysOf(it));
        i.putExtra(Config.EXTRA_ROM, rom);
        i.putExtra(Config.EXTRA_TITLE, it.label);
        i.putExtra(Config.EXTRA_FRESH, fresh);
        start(i);
    }

    private String sysOf(XmbItem it) {
        for (int i = 0; i < sysCols.length; i++) if (sysCols[i].items.contains(it)) return Config.SYSTEMS[i].id;
        return null;
    }

    private void launchApp(ComponentName cn) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(cn);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        start(i);
    }

    private void start(Intent i) {
        try {
            startActivity(i);
        } catch (Exception e) {
            xmb.flash("Cannot open");
        }
    }
}
