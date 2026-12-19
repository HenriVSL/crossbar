package org.crossbar.launcher;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Emulator screen (":emu" process). Started by the launcher with Config.EXTRA_* extras. */
public class EmuActivity extends Activity implements EmuMenu.Listener {
    private static final String TAG = "CrossBarEmu";

    // RETRO_DEVICE_ID_JOYPAD_*
    private static final int J_B = 0, J_Y = 1, J_SELECT = 2, J_START = 3, J_UP = 4, J_DOWN = 5, J_LEFT = 6,
            J_RIGHT = 7, J_A = 8, J_X = 9, J_L = 10, J_R = 11;
    // Button actions (per system, per physical button; see Config.PREF_KEYS). 1..12 = retropad, then hotkeys.
    private static final String[] ACT_IDS = {"none", "up", "down", "left", "right", "a", "b", "x", "y", "l", "r",
            "start", "select", "turbo", "turbo_hold", "save", "load", "menu"};
    private static final String[] ACT_NAMES = {"None", "Up", "Down", "Left", "Right", "A", "B", "X", "Y", "L", "R",
            "Start", "Select", "Toggle turbo", "Hold turbo", "Save state", "Load state", "Open menu"};
    private static final int A_UP = 1, A_DOWN = 2, A_LEFT = 3, A_RIGHT = 4, A_A = 5, A_B = 6, A_X = 7, A_Y = 8,
            A_L = 9, A_R = 10, A_START = 11, A_SELECT = 12, A_TURBO = 13, A_TURBO_HOLD = 14, A_SAVE = 15,
            A_LOAD = 16, A_MENU = 17;
    private static final int[] ACT_JOY = {-1, J_UP, J_DOWN, J_LEFT, J_RIGHT, J_A, J_B, J_X, J_Y, J_L, J_R,
            J_START, J_SELECT};
    private static final String[] BTN_NAMES = {null, "D-pad Up", "D-pad Down", "D-pad Left", "D-pad Right",
            "Cross", "Circle", "Square", "Triangle", "L", "R", "Start", "Select"};
    private static final int[] BASE_SPEEDS = {1, 2, 3, 4}, TURBO_SPEEDS = {2, 3, 4, 6, 8};

    private static final int PAGE_MAIN = 0, PAGE_SPEED = 1, PAGE_CONTROLS = 2, PAGE_DISPLAY = 3;
    private static final String[] MAIN_ROWS = {"Resume", "Save state", "Load state", "Reset", "Speed", "Controls",
            "Display", "Exit game"};
    private static final int M_RESUME = 0, M_SAVE = 1, M_LOAD = 2, M_RESET = 3, M_SPEED = 4, M_CONTROLS = 5,
            M_DISPLAY = 6, M_EXIT = 7;

    private static final String[] SCALE_NAMES = {"Aspect", "Stretch", "Integer"};
    private static final String[] SCALE_PREFS = {"aspect", "stretch", "integer"};

    private Config.Sys sys;
    private String rom, title;
    private boolean fresh;
    private SharedPreferences prefs, emuPrefs;
    private final int[] keys = new int[Config.BTN_SELECT + 1];   // action per Config.BTN_*
    private int baseSpeed, turboSpeed, turboHold, page;
    private boolean ffAudio, turboOn;
    private int scale;
    private boolean smooth, showFps, autoResume;

    private FrameLayout root;
    private TextView loadingText;
    private GLSurfaceView gl;
    private EmuMenu menu;
    private final Handler handler = new Handler();

    private volatile boolean started, exiting;
    private boolean resumed, failed;
    private int held;   // Config.BTN_* bits currently down (retropad actions only)

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        sys = Config.sysById(String.valueOf(getIntent().getStringExtra(Config.EXTRA_SYSTEM)));
        rom = getIntent().getStringExtra(Config.EXTRA_ROM);
        title = getIntent().getStringExtra(Config.EXTRA_TITLE);
        fresh = getIntent().getBooleanExtra(Config.EXTRA_FRESH, false);
        if (title == null && rom != null) title = Config.baseName(rom);

        prefs = getSharedPreferences(Config.PREFS, MODE_PRIVATE);
        emuPrefs = getSharedPreferences(Config.EMU_PREFS, MODE_PRIVATE);
        scale = Math.max(0, java.util.Arrays.asList(SCALE_PREFS).indexOf(prefs.getString(Config.PREF_SCALE, "aspect")));
        smooth = prefs.getBoolean(Config.PREF_SMOOTH, true);
        showFps = prefs.getBoolean(Config.PREF_SHOWFPS, false);
        autoResume = prefs.getBoolean(Config.PREF_AUTORESUME, true);

        if (sys != null) loadSystemSettings();

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        loadingText = new TextView(this);
        loadingText.setTextColor(0xFFFFFFFF);
        loadingText.setTextSize(18);
        loadingText.setGravity(Gravity.CENTER);
        loadingText.setText("Loading…\n" + (title != null ? title : ""));
        root.addView(loadingText, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        if (sys == null || rom == null) { fail("No game given"); return; }
        new Thread("emu-load") {
            @Override public void run() {
                final String err = prepare();
                runOnUiThread(new Runnable() { public void run() { onLoaded(err); } });
            }
        }.start();
    }

    /** Background thread: extract zip, load core + game, SRAM, auto-resume state. */
    private String prepare() {
        try {
            Config.ensureDirs();
            File romFile = new File(rom);
            if (!romFile.isFile()) return "ROM not found: " + rom;
            if (rom.toLowerCase().endsWith(".zip")) romFile = extract(romFile);
            String core = getApplicationInfo().nativeLibraryDir + "/" + sys.coreLib;
            String err = Native.load(core, romFile.getAbsolutePath(), Config.SYSTEM_DIR.getAbsolutePath(),
                    Config.SAVES_DIR.getAbsolutePath(), new String[] {
                            "gpsp_drc", "enabled", "gpsp_bios", "auto", "gpsp_frameskip", "auto",
                            "snes9x_2005_frameskip", "auto", "fceumm_sndrate_hint", "44KHz"});
            if (err != null) return err;
            Native.cmd(Native.OP_LOAD_SRAM, Config.sramFile(rom).getPath());
            File auto = Config.autoStateFile(rom);
            if (autoResume && !fresh && auto.exists()) Native.cmd(Native.OP_LOAD_STATE, auto.getPath());
            return null;
        } catch (Throwable t) {
            Log.e(TAG, "prepare", t);
            return t.getMessage() != null ? t.getMessage() : t.toString();
        }
    }

    /** Extract the first ROM inside a zip into the cache dir; reuse it if the same zip was extracted last time. */
    private File extract(File zip) throws IOException {
        File cache = getCacheDir(), marker = new File(cache, "rom.src");
        String key = zip.getAbsolutePath() + "\n" + zip.length();
        String[] m = readMarker(marker);
        if (m != null && m.length == 4 && key.equals(m[0] + "\n" + m[1])) {
            File f = new File(m[2]);
            if (f.length() == Long.parseLong(m[3])) { Log.i(TAG, "reusing extracted " + f); return f; }
        }
        long t0 = System.currentTimeMillis();
        ZipFile z = new ZipFile(zip);
        try {
            ZipEntry pick = null;
            for (Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements() && pick == null; ) {
                ZipEntry en = e.nextElement();
                if (!en.isDirectory() && sys.acceptsRaw(en.getName().toLowerCase())) pick = en;
            }
            if (pick == null) throw new IOException("No " + sys.name + " ROM inside " + zip.getName());
            File[] old = cache.listFiles();
            if (old != null) for (File f : old) if (f.isFile()) f.delete();
            File out = new File(cache, new File(pick.getName()).getName());
            InputStream in = z.getInputStream(pick);
            OutputStream os = new FileOutputStream(out);
            try {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) os.write(buf, 0, n);
            } finally { in.close(); os.close(); }
            OutputStream ms = new FileOutputStream(marker);
            ms.write((key + "\n" + out.getAbsolutePath() + "\n" + out.length() + "\n").getBytes("UTF-8"));
            ms.close();
            Log.i(TAG, "extracted " + out + " in " + (System.currentTimeMillis() - t0) + " ms");
            return out;
        } finally { z.close(); }
    }

    private static String[] readMarker(File f) {
        try {
            InputStream in = new FileInputStream(f);
            byte[] b = new byte[(int) Math.min(f.length(), 4096)];
            int n = in.read(b);
            in.close();
            return new String(b, 0, Math.max(n, 0), "UTF-8").split("\n");
        } catch (IOException e) {
            return null;
        }
    }

    private void onLoaded(String err) {
        if (exiting) return;
        if (err != null) { fail(err); return; }
        root.removeView(loadingText);
        gl = new GLSurfaceView(this);
        gl.setEGLContextClientVersion(2);
        gl.setEGLConfigChooser(5, 6, 5, 0, 0, 0);
        gl.getHolder().setFormat(PixelFormat.RGB_565);
        gl.setRenderer(new GLSurfaceView.Renderer() {
            public void onSurfaceCreated(GL10 g, EGLConfig c) { Native.glInit(); }
            public void onSurfaceChanged(GL10 g, int w, int h) { Native.glResize(w, h); }
            public void onDrawFrame(GL10 g) { Native.glDraw(); }
        });
        root.addView(gl, new FrameLayout.LayoutParams(-1, -1));
        menu = new EmuMenu(this, title, this);
        root.addView(menu, new FrameLayout.LayoutParams(-1, -1));
        applyVideo();
        applySpeed();
        Native.start();
        started = true;
        if (!resumed) { Native.pause(true); gl.onPause(); }
        handler.post(fpsTick);
    }

    private void fail(String err) {
        failed = true;
        loadingText.setText("Cannot start game\n" + err + "\n\nPress any button");
    }

    private final Runnable fpsTick = new Runnable() {
        public void run() {
            if (exiting || menu == null) return;
            if (showFps) {
                float[] s = Native.stats();
                String f = String.format("%.1f fps", s[0]);
                if (s[3] > 0 && s[0] > s[3] * 1.2f) f += String.format(" (%.1fx)", s[0] / s[3]);
                if (s[1] < s[0] - 0.5f) f += String.format(" (%.0f drawn)", s[1]);
                menu.fps = f + String.format("  cpu %.0f%%", s[2]);
            } else menu.fps = null;
            menu.invalidate();
            handler.postDelayed(this, 1000);
        }
    };

    private void applyVideo() {
        Native.setVideo(scale, smooth, sys == Config.GBA ? 3f / 2f : 4f / 3f);
        if (gl != null) gl.requestRender();
    }

    // ---------------------------------------------------------------- per-system speed + controls

    private String pk(String key) { return key + "_" + sys.id; }

    private void defaultKeys() {
        boolean nes = sys == Config.NES;   // PS layout: Cross=B, Circle=A, Square=Y, Triangle=X (NES: B, A)
        int[] d = {0, A_UP, A_DOWN, A_LEFT, A_RIGHT, A_B, A_A, nes ? A_B : A_Y, nes ? A_A : A_X, A_L, A_R,
                A_START, A_SELECT};
        System.arraycopy(d, 0, keys, 0, keys.length);
    }

    private void loadSystemSettings() {
        baseSpeed = pick(BASE_SPEEDS, emuPrefs.getInt(pk(Config.PREF_SPEED_BASE), 1));
        turboSpeed = pick(TURBO_SPEEDS, emuPrefs.getInt(pk(Config.PREF_SPEED_TURBO), 2));
        ffAudio = emuPrefs.getBoolean(pk(Config.PREF_FF_AUDIO), false);
        defaultKeys();
        String[] k = emuPrefs.getString(pk(Config.PREF_KEYS), "").split(",");
        for (int b = 1; b < keys.length && b - 1 < k.length; b++) {
            int a = java.util.Arrays.asList(ACT_IDS).indexOf(k[b - 1]);
            if (a >= 0) keys[b] = a;
        }
    }

    private void saveSystemSettings() {
        StringBuilder k = new StringBuilder();
        for (int b = 1; b < keys.length; b++) k.append(b > 1 ? "," : "").append(ACT_IDS[keys[b]]);
        emuPrefs.edit().putInt(pk(Config.PREF_SPEED_BASE), baseSpeed).putInt(pk(Config.PREF_SPEED_TURBO), turboSpeed)
                .putBoolean(pk(Config.PREF_FF_AUDIO), ffAudio).putString(pk(Config.PREF_KEYS), k.toString()).commit();
    }

    private static int pick(int[] list, int v) {
        for (int x : list) if (x == v) return v;
        return list[0];
    }

    private static int cycle(int[] list, int v, int dir) {
        int i = 0;
        while (i < list.length && list[i] != v) i++;
        return list[((i % list.length) + (dir < 0 ? list.length - 1 : 1)) % list.length];
    }

    private int currentSpeed() { return turboOn || turboHold != 0 ? turboSpeed : baseSpeed; }

    private void applySpeed() {
        int n = currentSpeed();
        Native.setSpeed(n, ffAudio);
        if (menu != null) {
            menu.speed = n > 1 ? n + "x" : null;
            menu.invalidate();
        }
    }

    private void updateInput() {
        int m = 0;
        for (int b = 1; b < keys.length; b++)
            if ((held & (1 << b)) != 0 && keys[b] >= A_UP && keys[b] <= A_SELECT) m |= 1 << ACT_JOY[keys[b]];
        Native.setInput(m);
    }

    private void saveState() {
        menu.message(Native.cmd(Native.OP_SAVE_STATE, Config.stateFile(rom).getPath()) >= 0
                ? "State saved" : "Saving state failed");
    }

    private void loadState() {
        if (!Config.stateFile(rom).exists()) { menu.message("No saved state"); return; }
        menu.message(Native.cmd(Native.OP_LOAD_STATE, Config.stateFile(rom).getPath()) >= 0
                ? "State loaded" : "Loading state failed");
    }

    // ---------------------------------------------------------------- input

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_MULTIPLE) return true;
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        int b = Config.button(e);   // scancode based: D-pad keycodes are rotated in landscape
        if (!started) {
            if (failed && down) exitGame();
            return true;
        }
        if (menu.open) {
            if (down) menu.button(b);
            return true;
        }
        if (b == Config.BTN_MENU || b == Config.BTN_BACK) {
            if (down && e.getRepeatCount() == 0) openMenu();
            return true;
        }
        if (b > Config.BTN_NONE && b < keys.length) {
            int a = keys[b];
            boolean first = down && e.getRepeatCount() == 0;
            if (a == A_TURBO_HOLD) {
                turboHold = down ? turboHold | (1 << b) : turboHold & ~(1 << b);
                applySpeed();
            } else if (a >= A_TURBO) {
                if (!first) return true;
                if (a == A_TURBO) { turboOn = !turboOn; applySpeed(); }
                else if (a == A_SAVE) saveState();
                else if (a == A_LOAD) loadState();
                else if (a == A_MENU) openMenu();
            } else {
                held = down ? held | (1 << b) : held & ~(1 << b);
                updateInput();
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- menu

    private void openMenu() {
        held = 0;
        Native.setInput(0);
        if (turboHold != 0) { turboHold = 0; applySpeed(); }
        Native.pause(true);
        gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        showPage(PAGE_MAIN, 0);
        menu.open = true;
        menu.invalidate();
    }

    private void closeMenu() {
        menu.open = false;
        menu.invalidate();
        gl.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        if (resumed) Native.pause(false);
    }

    private void showPage(int p, int sel) {
        page = p;
        switch (p) {
            case PAGE_MAIN: menu.setPage(sys.name, MAIN_ROWS, sel); break;
            case PAGE_SPEED:
                menu.setPage(sys.name + " · Speed", new String[] {"Turbo", "Base speed", "Turbo speed",
                        "Fast-forward audio"}, sel);
                break;
            case PAGE_CONTROLS: {
                String[] rows = new String[keys.length];
                System.arraycopy(BTN_NAMES, 1, rows, 0, keys.length - 1);
                rows[keys.length - 1] = "Reset to defaults";
                menu.setPage(sys.name + " · Controls", rows, sel);
                break;
            }
            case PAGE_DISPLAY: menu.setPage("Display", new String[] {"Screen", "Filter", "Show FPS"}, sel); break;
        }
        refreshPage();
    }

    private void refreshPage() {
        String[] v = menu.values;
        java.util.Arrays.fill(menu.cycles, page != PAGE_MAIN);
        switch (page) {
            case PAGE_MAIN:
                menu.disabled[M_LOAD] = !Config.stateFile(rom).exists();
                v[M_SPEED] = (turboOn ? "Turbo " : "") + currentSpeed() + "x  ›";
                v[M_CONTROLS] = v[M_DISPLAY] = "›";
                break;
            case PAGE_SPEED:
                v[0] = turboOn ? "On" : "Off";
                v[1] = baseSpeed + "x";
                v[2] = turboSpeed + "x";
                v[3] = ffAudio ? "On" : "Mute";
                break;
            case PAGE_CONTROLS:
                for (int b = 1; b < keys.length; b++) v[b - 1] = ACT_NAMES[keys[b]];
                menu.cycles[keys.length - 1] = false;
                break;
            case PAGE_DISPLAY:
                v[0] = SCALE_NAMES[scale];
                v[1] = smooth ? "Smooth" : "Sharp";
                v[2] = showFps ? "On" : "Off";
                break;
        }
        menu.invalidate();
    }

    public void onMenuBack(boolean close) {
        if (close || page == PAGE_MAIN) closeMenu();
        else showPage(PAGE_MAIN, page == PAGE_SPEED ? M_SPEED : page == PAGE_CONTROLS ? M_CONTROLS : M_DISPLAY);
    }

    public void onMenuItem(int row, int dir) {
        int d = dir == 0 ? 1 : dir;
        switch (page) {
            case PAGE_MAIN:
                switch (row) {
                    case M_RESUME: closeMenu(); break;
                    case M_SAVE: saveState(); closeMenu(); break;
                    case M_LOAD: loadState(); closeMenu(); break;
                    case M_RESET: Native.cmd(Native.OP_RESET, null); closeMenu(); break;
                    case M_SPEED: showPage(PAGE_SPEED, 0); break;
                    case M_CONTROLS: showPage(PAGE_CONTROLS, 0); break;
                    case M_DISPLAY: showPage(PAGE_DISPLAY, 0); break;
                    case M_EXIT: exitGame(); break;
                }
                return;
            case PAGE_SPEED:
                if (row == 0) turboOn = !turboOn;
                else if (row == 1) baseSpeed = cycle(BASE_SPEEDS, baseSpeed, d);
                else if (row == 2) turboSpeed = cycle(TURBO_SPEEDS, turboSpeed, d);
                else ffAudio = !ffAudio;
                saveSystemSettings();
                applySpeed();
                break;
            case PAGE_CONTROLS:
                if (row < keys.length - 1) {
                    keys[row + 1] = (keys[row + 1] + d + ACT_IDS.length) % ACT_IDS.length;
                } else {
                    defaultKeys();
                    menu.message("Controls reset to defaults");
                }
                saveSystemSettings();
                break;
            case PAGE_DISPLAY:
                if (row == 0) {
                    scale = (scale + (d > 0 ? 1 : SCALE_PREFS.length - 1)) % SCALE_PREFS.length;
                    prefs.edit().putString(Config.PREF_SCALE, SCALE_PREFS[scale]).commit();
                } else if (row == 1) {
                    smooth = !smooth;
                    prefs.edit().putBoolean(Config.PREF_SMOOTH, smooth).commit();
                } else {
                    showFps = !showFps;
                    prefs.edit().putBoolean(Config.PREF_SHOWFPS, showFps).commit();
                }
                applyVideo();
                break;
        }
        refreshPage();
    }

    // ---------------------------------------------------------------- lifecycle

    /** singleTask: a different game while one is running -> save, exit this process, relaunch shortly. */
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (rom != null && rom.equals(i.getStringExtra(Config.EXTRA_ROM)) && !i.getBooleanExtra(Config.EXTRA_FRESH, false)) return;
        i.setClass(this, EmuActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_CANCEL_CURRENT);
        ((AlarmManager) getSystemService(ALARM_SERVICE)).set(AlarmManager.RTC, System.currentTimeMillis() + 400, pi);
        exitGame();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (started && !exiting) {
            gl.onResume();
            if (!menu.open) Native.pause(false);
        }
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        if (started && !exiting) {
            Native.pause(true);
            gl.onPause();
            Native.cmd(Native.OP_SAVE_SRAM, Config.sramFile(rom).getPath());
        }
    }

    @Override protected void onStop() {
        super.onStop();
        if (!isFinishing()) exitGame();   // Home pressed / covered: save and free the process
    }

    /** Save SRAM + auto state, unload the core, kill the :emu process so its RAM goes back. */
    private void exitGame() {
        if (exiting) return;
        exiting = true;
        if (started) {
            Native.pause(true);
            Native.cmd(Native.OP_SAVE_SRAM, Config.sramFile(rom).getPath());
            if (autoResume) Native.cmd(Native.OP_SAVE_STATE, Config.autoStateFile(rom).getPath());
            Native.quit();
        }
        finish();
        System.exit(0);
    }
}
