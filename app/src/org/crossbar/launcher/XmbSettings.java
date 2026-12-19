package org.crossbar.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.StatFs;
import android.provider.Settings;
import android.view.WindowManager;

import java.io.OutputStream;
import java.util.List;

/** The Settings column: system toggles, info rows, system-settings links, launcher/emulator options, power. */
final class XmbSettings {
    static final int S_WIFI = 100, S_BT = 101, S_BRIGHT = 102, S_VOLUME = 103, S_BATT = 104, S_SD = 105, S_INT = 106,
            S_RAM = 107, S_LINK = 108, S_THEME = 109, S_SCALE = 110, S_SMOOTH = 111, S_RESUME = 112, S_FPS = 113,
            S_REBOOT = 114, S_POWEROFF = 115, S_CPU_MAX = 116, S_CPU_GOV = 117, S_CPU_NOW = 118;
    static final int M_REBOOT_OK = 150, M_POWEROFF_OK = 151, M_CANCEL = 152;

    private static final String[] SCALES = {"aspect", "stretch", "integer"};
    private static final String[] SCALE_NAMES = {"Keep aspect", "Stretch", "Integer scale"};

    private final Activity act;
    private final XmbView xmb;
    final XmbItem.Column column = new XmbItem.Column("settings", "Settings", XmbGlyphs.GEAR);
    private final XmbItem wifi, bt, bright, volume, batt, sd, internal, ram, theme, scale, smooth, resume, fps;
    private final XmbItem cpuMax, cpuGov, cpuNow;
    private int cpuStep = 1, cpuGovIdx;          // what the rows show (pending or read back from sysfs)
    private String cpuGovName = CpuControl.DEFAULT_GOV;
    private int cpuSeq, cpuCur = -1;             // cpuSeq: bumps on every change, stale applies are ignored
    private boolean cpuPending;
    private final Handler handler = new Handler();
    private Intent battery;

    XmbSettings(Activity act, XmbView xmb) {
        this.act = act;
        this.xmb = xmb;
        wifi = add(XmbGlyphs.WIFI, S_WIFI, "Wi-Fi", null);
        bt = add(XmbGlyphs.BT, S_BT, "Bluetooth", null);
        bright = add(XmbGlyphs.SUN, S_BRIGHT, "Brightness", null);
        bright.adjustable = true;
        volume = add(XmbGlyphs.SPEAKER, S_VOLUME, "Volume", "Media volume");
        volume.adjustable = true;
        batt = add(XmbGlyphs.BATTERY, S_BATT, "Battery", null);
        sd = add(XmbGlyphs.SD, S_SD, "SD card", null);
        internal = add(XmbGlyphs.STORAGE, S_INT, "Internal storage", null);
        ram = add(XmbGlyphs.RAM, S_RAM, "Memory", null);
        theme = add(XmbGlyphs.THEME, S_THEME, "Theme color", null);
        theme.adjustable = true;
        scale = add(XmbGlyphs.SCREEN, S_SCALE, "Emulator screen", null);
        scale.adjustable = true;
        smooth = add(XmbGlyphs.FILTER, S_SMOOTH, "Smooth filter", "Bilinear filtering of the game picture");
        resume = add(XmbGlyphs.RESUME, S_RESUME, "Auto-resume", "Save on exit, continue where you left off");
        fps = add(XmbGlyphs.FPS, S_FPS, "Show FPS", null);
        cpuMax = add(XmbGlyphs.CHIP, S_CPU_MAX, "CPU max speed", null);
        cpuMax.adjustable = true;
        cpuGov = add(XmbGlyphs.TUNE, S_CPU_GOV, "CPU governor", null);
        cpuGov.adjustable = true;
        cpuNow = add(XmbGlyphs.FPS, S_CPU_NOW, "CPU now", null);
        link(XmbGlyphs.WIFI, "Wi-Fi settings", Settings.ACTION_WIFI_SETTINGS);
        link(XmbGlyphs.BT, "Bluetooth settings", Settings.ACTION_BLUETOOTH_SETTINGS);
        link(XmbGlyphs.SCREEN, "Display settings", Settings.ACTION_DISPLAY_SETTINGS);
        link(XmbGlyphs.SPEAKER, "Sound settings", Settings.ACTION_SOUND_SETTINGS);
        link(XmbGlyphs.CLOCK, "Date & time", Settings.ACTION_DATE_SETTINGS);
        link(XmbGlyphs.APPS, "Applications", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS);
        link(XmbGlyphs.SD, "Storage settings", Settings.ACTION_MEMORY_CARD_SETTINGS);
        link(XmbGlyphs.GEAR, "All settings", Settings.ACTION_SETTINGS);
        add(XmbGlyphs.REBOOT, S_REBOOT, "Restart", null);
        add(XmbGlyphs.POWER, S_POWEROFF, "Power off", null);
    }

    private XmbItem add(int glyph, int action, String label, String sub) {
        XmbItem it = new XmbItem(glyph, action, label, sub, null);
        column.items.add(it);
        return it;
    }

    private void link(int glyph, String label, String intentAction) {
        add(glyph, S_LINK, label, "Android settings").data = intentAction;
    }

    private SharedPreferences prefs() {
        // re-fetched each time: on API 10 this reloads the file if the :emu process changed it
        return act.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE);
    }

    static int themePref(Context c) {
        return c.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).getInt(Config.PREF_THEME, 0);
    }

    // ------------------------------------------------------------ values

    void refreshAll() {
        refreshWifi(); refreshBt(); refreshBrightness(); refreshVolume(); refreshStorage(); refreshOptions(); refreshCpu();
        xmb.invalidate();
    }

    void refreshWifi() {
        WifiManager wm = (WifiManager) act.getSystemService(Context.WIFI_SERVICE);
        int st = wm.getWifiState();
        String v = "Off", sub = null;
        int bar = -1;
        if (st == WifiManager.WIFI_STATE_ENABLING) v = "Turning on…";
        else if (st == WifiManager.WIFI_STATE_DISABLING) v = "Turning off…";
        else if (st == WifiManager.WIFI_STATE_ENABLED) {
            v = "On";
            bar = 0;
            WifiInfo wi = wm.getConnectionInfo();
            if (wi != null && wi.getNetworkId() != -1 && wi.getSSID() != null) {
                sub = "Connected to " + wi.getSSID();
                bar = 1 + WifiManager.calculateSignalLevel(wi.getRssi(), 3);
            } else sub = "Not connected";
        }
        wifi.value = v;
        wifi.sub = sub;
        xmb.setWifi(bar);
    }

    void refreshBt() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) { bt.value = "Unavailable"; return; }
        switch (a.getState()) {
            case BluetoothAdapter.STATE_ON: bt.value = "On"; break;
            case BluetoothAdapter.STATE_TURNING_ON: bt.value = "Turning on…"; break;
            case BluetoothAdapter.STATE_TURNING_OFF: bt.value = "Turning off…"; break;
            default: bt.value = "Off";
        }
    }

    void refreshBrightness() {
        int b = Settings.System.getInt(act.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        boolean auto = Settings.System.getInt(act.getContentResolver(), "screen_brightness_mode", 0) == 1;
        bright.level = b / 255f;
        bright.value = Math.round(b * 100 / 255f) + "%";
        bright.sub = auto ? "Automatic · adjust to switch to manual" : null;
    }

    void refreshVolume() {
        AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
        int v = am.getStreamVolume(AudioManager.STREAM_MUSIC), max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        volume.level = max > 0 ? v / (float) max : 0;
        volume.value = v == 0 ? "Muted" : v + " / " + max;
    }

    void setBattery(Intent i) {
        battery = i;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int pct = level < 0 ? -1 : level * 100 / Math.max(1, scale);
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0), plug = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        boolean chg = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
        xmb.setBattery(pct, chg && plug != 0);
        String st;
        switch (status) {
            case BatteryManager.BATTERY_STATUS_CHARGING:
                st = plug == BatteryManager.BATTERY_PLUGGED_USB ? "Charging (USB)" : "Charging (AC)"; break;
            case BatteryManager.BATTERY_STATUS_FULL: st = "Full"; break;
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING: st = "Not charging"; break;
            default: st = "Discharging";
        }
        int t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0), mv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
        batt.value = pct < 0 ? "?" : pct + "%";
        batt.sub = st + "  ·  " + (t / 10) + "." + (Math.abs(t) % 10) + " °C  ·  "
                + (mv / 1000) + "." + String.format("%02d", (mv % 1000) / 10) + " V";
        batt.level = pct / 100f;
    }

    void refreshStorage() {
        long[] s = stat(Config.SDCARD.getPath());
        sd.value = s == null ? "Not mounted" : size(s[0]) + " free";
        sd.sub = s == null ? null : "of " + size(s[1]) + "  ·  " + Config.SDCARD.getPath();
        s = stat("/data");
        internal.value = s == null ? "?" : size(s[0]) + " free";
        internal.sub = s == null ? null : "of " + size(s[1]);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        ((ActivityManager) act.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mi);
        ram.value = size(mi.availMem) + " free";
        ram.sub = "Press Cross to close background apps";
    }

    private void refreshOptions() {
        SharedPreferences p = prefs();
        int t = XmbBackground.norm(p.getInt(Config.PREF_THEME, 0));
        theme.value = XmbBackground.NAMES[t];
        theme.swatch = XmbBackground.accent(t);
        String sc = p.getString(Config.PREF_SCALE, "aspect");
        int si = 0;
        for (int i = 0; i < SCALES.length; i++) if (SCALES[i].equals(sc)) si = i;
        scale.value = SCALE_NAMES[si];
        scale.sub = si == 0 ? "Full height, original aspect ratio" : si == 1 ? "Fill the whole screen" : "Sharp whole-pixel scaling";
        smooth.value = p.getBoolean(Config.PREF_SMOOTH, true) ? "On" : "Off";
        resume.value = p.getBoolean(Config.PREF_AUTORESUME, true) ? "On" : "Off";
        fps.value = p.getBoolean(Config.PREF_SHOWFPS, false) ? "On" : "Off";
    }

    private static long[] stat(String path) {
        try {
            StatFs fs = new StatFs(path);
            long bs = fs.getBlockSize();
            return new long[] {bs * fs.getAvailableBlocks(), bs * fs.getBlockCount()};
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String size(long b) {
        if (b >= 1L << 30) return String.format("%.1f GB", b / (double) (1L << 30));
        return (b >> 20) + " MB";
    }

    // ------------------------------------------------------------ actions

    /** Cross / Start on a settings row. */
    void activate(XmbItem it) {
        switch (it.action) {
            case S_WIFI: {
                WifiManager wm = (WifiManager) act.getSystemService(Context.WIFI_SERVICE);
                int st = wm.getWifiState();
                wm.setWifiEnabled(!(st == WifiManager.WIFI_STATE_ENABLED || st == WifiManager.WIFI_STATE_ENABLING));
                refreshWifi();
                break;
            }
            case S_BT: {
                BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
                if (a == null) return;
                if (a.isEnabled()) a.disable(); else a.enable();
                refreshBt();
                break;
            }
            case S_BRIGHT: case S_VOLUME: case S_THEME: case S_SCALE: case S_CPU_GOV:
                adjust(it, 1);
                break;
            case S_BATT:
                start(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY));
                break;
            case S_SD:
                start(new Intent(Settings.ACTION_MEMORY_CARD_SETTINGS));
                break;
            case S_INT:
                start(new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS));
                break;
            case S_RAM:
                freeMemory();
                break;
            case S_LINK:
                start(new Intent((String) it.data));
                break;
            case S_SMOOTH: toggle(Config.PREF_SMOOTH, true); break;
            case S_RESUME: toggle(Config.PREF_AUTORESUME, true); break;
            case S_FPS: toggle(Config.PREF_SHOWFPS, false); break;
            case S_REBOOT:
                xmb.showMenu("Restart the system?", new String[] {"Cancel", "Restart"},
                        new int[] {M_CANCEL, M_REBOOT_OK}, it, 0);
                break;
            case S_POWEROFF:
                xmb.showMenu("Turn the power off?", new String[] {"Cancel", "Power off"},
                        new int[] {M_CANCEL, M_POWEROFF_OK}, it, 0);
                break;
        }
        xmb.invalidate();
    }

    /** Left/right on an adjustable row. Returns false if the row isn't adjustable. */
    boolean adjust(XmbItem it, int dir) {
        switch (it.action) {
            case S_BRIGHT: {
                int b = Settings.System.getInt(act.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
                int pct = Math.round(b * 100 / 255f);
                pct = Math.max(10, Math.min(100, (pct + 5) / 10 * 10 + dir * 10));
                b = Math.round(pct * 255 / 100f);
                try {
                    Settings.System.putInt(act.getContentResolver(), "screen_brightness_mode", 0);
                    Settings.System.putInt(act.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, b);
                } catch (SecurityException e) {
                    xmb.flash("No permission to change brightness");
                }
                applyWindowBrightness(b);
                refreshBrightness();
                break;
            }
            case S_VOLUME: {
                AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int v = Math.max(0, Math.min(max, am.getStreamVolume(AudioManager.STREAM_MUSIC) + dir));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
                refreshVolume();
                break;
            }
            case S_THEME: {
                int t = XmbBackground.norm(prefs().getInt(Config.PREF_THEME, 0) + dir);
                prefs().edit().putInt(Config.PREF_THEME, t).commit();
                xmb.setTheme(t);
                refreshOptions();
                break;
            }
            case S_SCALE: {
                String sc = prefs().getString(Config.PREF_SCALE, "aspect");
                int si = 0;
                for (int i = 0; i < SCALES.length; i++) if (SCALES[i].equals(sc)) si = i;
                si = (si + dir + SCALES.length) % SCALES.length;
                prefs().edit().putString(Config.PREF_SCALE, SCALES[si]).commit();
                refreshOptions();
                break;
            }
            case S_CPU_MAX: {
                int n = Math.max(0, Math.min(CpuControl.STEPS.length - 1, cpuStep + dir));
                if (n == cpuStep) return false;
                cpuStep = n;
                cpuChanged();
                break;
            }
            case S_CPU_GOV: {
                int n = CpuControl.GOVS.length;
                cpuGovIdx = cpuGovIdx < 0 ? 0 : (cpuGovIdx + dir + n) % n;
                cpuGovName = CpuControl.GOVS[cpuGovIdx];
                cpuChanged();
                break;
            }
            default:
                return false;
        }
        xmb.invalidate();
        return true;
    }

    // ------------------------------------------------------------ CPU

    /** Re-read max speed / governor from sysfs (unless a change is waiting to be applied). */
    void refreshCpu() {
        if (!cpuPending) {
            int max = CpuControl.readKHz("scaling_max_freq");
            if (max > 0) cpuStep = CpuControl.stepIndex(max);
            String g = CpuControl.read("scaling_governor");
            if (g != null) { cpuGovName = g; cpuGovIdx = CpuControl.govIndex(g); }
        }
        cpuCur = -1;
        tickCpu();
        showCpu();
    }

    /** Cheap periodic update of the "CPU now" row; returns true if it changed. */
    boolean tickCpu() {
        int max = CpuControl.readKHz("scaling_max_freq");
        String g = CpuControl.read("scaling_governor");
        boolean changed = false;
        // the boot script applies the saved speed 60 s after boot: follow changes made outside the UI
        if (!cpuPending && max > 0 && CpuControl.stepIndex(max) != cpuStep) {
            cpuStep = CpuControl.stepIndex(max);
            if (g != null) { cpuGovName = g; cpuGovIdx = CpuControl.govIndex(g); }
            showCpu();
            changed = true;
        }
        int cur = CpuControl.readKHz("scaling_cur_freq");
        if (cur == cpuCur) return changed;
        cpuCur = cur;
        cpuNow.value = cur > 0 ? cur / 1000 + " MHz" : "?";
        cpuNow.sub = max > 0 ? "Max " + max / 1000 + " MHz  \u00b7  " + g : null;
        return true;
    }

    private void showCpu() {
        int khz = CpuControl.STEPS[cpuStep];
        cpuMax.value = khz / 1000 + " MHz" + (khz == CpuControl.STOCK ? "  \u00b7  stock" : "");
        cpuMax.level = cpuStep / (float) (CpuControl.STEPS.length - 1);
        cpuMax.subColor = 0;
        if (CpuControl.wasReset() && !cpuPending) {
            cpuMax.sub = "Overclock was reset after unstable boots";
            cpuMax.subColor = 0xffc864;
        } else if (khz > CpuControl.WARN_ABOVE) {
            cpuMax.sub = "Overclocked \u2014 may be unstable";
            cpuMax.subColor = 0xffc864;
        } else if (khz < CpuControl.STOCK) cpuMax.sub = "Underclocked \u2014 saves battery";
        else cpuMax.sub = "Applies now and after every boot";
        cpuGov.value = cpuGovName;
        cpuGov.sub = cpuGovIdx >= 0 ? CpuControl.GOV_INFO[cpuGovIdx] : "Set outside CrossBar";
    }

    private final Runnable cpuApply = new Runnable() {
        @Override public void run() {
            final int seq = cpuSeq, khz = CpuControl.STEPS[cpuStep];
            final String gov = cpuGovIdx >= 0 ? CpuControl.GOVS[cpuGovIdx] : cpuGovName;
            new Thread("cpu") {
                @Override public void run() {
                    final boolean ok = CpuControl.apply(khz, gov);
                    act.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (seq != cpuSeq) return;   // a newer change is queued
                            cpuPending = false;
                            if (!ok) xmb.flash("Could not change CPU settings (root?)");
                            refreshCpu();
                            xmb.invalidate();
                        }
                    });
                }
            }.start();
        }
    };

    /** Show the new value at once; apply via su shortly after the last key press (key repeat friendly). */
    private void cpuChanged() {
        cpuPending = true;
        cpuSeq++;
        showCpu();
        handler.removeCallbacks(cpuApply);
        handler.postDelayed(cpuApply, 450);
    }

    void applyWindowBrightness(int b) {
        WindowManager.LayoutParams lp = act.getWindow().getAttributes();
        lp.screenBrightness = Math.max(10, b) / 255f;
        act.getWindow().setAttributes(lp);
    }

    /** Called from onResume: the system value may have been changed elsewhere; follow it. */
    void syncWindowBrightness() {
        WindowManager.LayoutParams lp = act.getWindow().getAttributes();
        if (lp.screenBrightness >= 0) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            act.getWindow().setAttributes(lp);
        }
    }

    private void toggle(String key, boolean def) {
        SharedPreferences p = prefs();
        p.edit().putBoolean(key, !p.getBoolean(key, def)).commit();
        refreshOptions();
    }

    private void start(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Exception e) {
            xmb.flash("Not available on this system");
        }
    }

    private void freeMemory() {
        ActivityManager am = (ActivityManager) act.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        long before = mi.availMem;
        List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
        String self = act.getPackageName();
        if (procs != null) for (ActivityManager.RunningAppProcessInfo p : procs) {
            if (p.importance < ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE || p.pkgList == null) continue;
            for (String pkg : p.pkgList) if (!pkg.startsWith(Config.PACKAGE) && !pkg.equals(self)) am.killBackgroundProcesses(pkg);
        }
        am.getMemoryInfo(mi);
        refreshStorage();
        long freed = Math.max(0, mi.availMem - before) >> 20;
        xmb.flash(freed > 0 ? "Freed " + freed + " MB" : "Nothing to free");
    }

    /** Confirmed power action: root shell gets the commands on stdin (no `su -c`, see NOTES). */
    void onMenu(int action) {
        if (action != M_REBOOT_OK && action != M_POWEROFF_OK) return;
        try {
            Process p = Runtime.getRuntime().exec("su");
            OutputStream o = p.getOutputStream();
            o.write((action == M_REBOOT_OK ? "sync\nreboot\n" : "sync\nreboot -p\n").getBytes());
            o.flush();
            o.close();
            xmb.flash(action == M_REBOOT_OK ? "Restarting…" : "Powering off…");
        } catch (Exception e) {
            xmb.flash("Root access denied");
        }
    }
}
