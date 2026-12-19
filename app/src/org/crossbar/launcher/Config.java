package org.crossbar.launcher;

import java.io.File;

/**
 * Shared contract between the launcher (HomeActivity, main process) and the
 * emulator (EmuActivity, ":emu" process). Keep this file small and API-10 safe.
 *
 * Launching a game:
 *   Intent i = new Intent(ctx, EmuActivity.class);
 *   i.putExtra(Config.EXTRA_SYSTEM, "gba");          // System.id
 *   i.putExtra(Config.EXTRA_ROM, "/mnt/sdcard/GBA/x.zip"); // .zip or raw rom
 *   i.putExtra(Config.EXTRA_TITLE, "Metroid Fusion");
 *   i.putExtra(Config.EXTRA_FRESH, false);            // true = ignore auto-resume state
 *   ctx.startActivity(i);
 */
public final class Config {
    private Config() {}

    public static final String PACKAGE = "org.crossbar.launcher";

    // ---- Physical buttons ----
    // Gingerbread's InputReader rotates DPAD *keycodes* with the display (our landscape activities
    // get rotation 1, so UP arrives as DPAD_LEFT etc.). Scancodes are never rotated and also tell
    // Circle (305) apart from the real Back key (158), so map from the scancode first.
    public static final int BTN_NONE = 0, BTN_UP = 1, BTN_DOWN = 2, BTN_LEFT = 3, BTN_RIGHT = 4,
            BTN_CROSS = 5, BTN_CIRCLE = 6, BTN_SQUARE = 7, BTN_TRIANGLE = 8, BTN_L = 9, BTN_R = 10,
            BTN_START = 11, BTN_SELECT = 12, BTN_MENU = 13, BTN_BACK = 14, BTN_SEARCH = 15;

    /** Physical Xperia Play button for a key event (rotation-proof), or BTN_NONE. */
    public static int button(android.view.KeyEvent e) {
        switch (e.getScanCode()) {
            // D-pad scancodes are portrait-oriented (kernel KEY_UP is physical LEFT when held
            // landscape); confirmed on the real buttons.
            case 106: return BTN_UP;
            case 105: return BTN_DOWN;
            case 103: return BTN_LEFT;
            case 108: return BTN_RIGHT;
            case 304: return BTN_CROSS;
            case 305: return BTN_CIRCLE;
            case 307: return BTN_SQUARE;
            case 308: return BTN_TRIANGLE;
            case 310: return BTN_L;
            case 311: return BTN_R;
            case 28:  return BTN_START;
            case 314: return BTN_SELECT;
            case 139: case 226: return BTN_MENU;   // Menu key and the "PS" key
            case 158: return BTN_BACK;
            case 217: return BTN_SEARCH;
        }
        // Fallback for other input devices (e.g. Bluetooth pads, `input keyevent`): keycodes.
        switch (e.getKeyCode()) {
            case android.view.KeyEvent.KEYCODE_DPAD_UP: return BTN_UP;
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN: return BTN_DOWN;
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT: return BTN_LEFT;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT: return BTN_RIGHT;
            case android.view.KeyEvent.KEYCODE_DPAD_CENTER:
            case android.view.KeyEvent.KEYCODE_ENTER: return BTN_CROSS;
            case android.view.KeyEvent.KEYCODE_BACK: return e.isAltPressed() ? BTN_CIRCLE : BTN_BACK;
            case android.view.KeyEvent.KEYCODE_BUTTON_A: return BTN_CROSS;
            case android.view.KeyEvent.KEYCODE_BUTTON_B: return BTN_CIRCLE;
            case android.view.KeyEvent.KEYCODE_BUTTON_X: return BTN_SQUARE;
            case android.view.KeyEvent.KEYCODE_BUTTON_Y: return BTN_TRIANGLE;
            case android.view.KeyEvent.KEYCODE_BUTTON_L1: return BTN_L;
            case android.view.KeyEvent.KEYCODE_BUTTON_R1: return BTN_R;
            case android.view.KeyEvent.KEYCODE_BUTTON_START: return BTN_START;
            case android.view.KeyEvent.KEYCODE_BUTTON_SELECT: return BTN_SELECT;
            case android.view.KeyEvent.KEYCODE_MENU: return BTN_MENU;
            case android.view.KeyEvent.KEYCODE_SEARCH: return BTN_SEARCH;
        }
        return BTN_NONE;
    }

    // ---- Intent extras (launcher -> emulator) ----
    public static final String EXTRA_SYSTEM = "system";
    public static final String EXTRA_ROM = "rom";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_FRESH = "fresh";

    // ---- Storage layout (SD card) ----
    public static final File SDCARD = new File("/mnt/sdcard");
    public static final File ROOT = new File(SDCARD, "CrossBar");
    /** libretro system dir: gba_bios.bin lives here. */
    public static final File SYSTEM_DIR = new File(ROOT, "system");
    /** Battery saves (.srm), named <rom basename without ext>.srm */
    public static final File SAVES_DIR = new File(ROOT, "saves");
    /** Save states: <base>.state (manual slot) and <base>.auto (auto-resume). */
    public static final File STATES_DIR = new File(ROOT, "states");

    // ---- Shared preferences (written by launcher, read by emulator at start) ----
    public static final String PREFS = "crossbar";
    public static final String PREF_SCALE = "scale";        // "aspect" (default) | "stretch" | "integer"
    public static final String PREF_SMOOTH = "smooth";      // boolean, default true (linear filter)
    public static final String PREF_AUTORESUME = "autoresume"; // boolean, default true
    public static final String PREF_THEME = "theme";        // int index into launcher color list
    public static final String PREF_SHOWFPS = "showfps";    // boolean, default false
    // Per-system emulator settings, written only by the in-game menu (:emu process) into their own prefs
    // file EMU_PREFS, so the launcher's cached copy of PREFS can never overwrite them.
    // Keys: key + "_" + Sys.id, e.g. "speed_base_gba".
    public static final String EMU_PREFS = "crossbar_emu";
    public static final String PREF_SPEED_BASE = "speed_base";   // int 1..4 (x normal speed), default 1
    public static final String PREF_SPEED_TURBO = "speed_turbo"; // int 2,3,4,6,8, default 2
    public static final String PREF_FF_AUDIO = "ffaudio";        // boolean, default false (mute while > 1x)
    public static final String PREF_KEYS = "keys";               // comma list, one action per button BTN_UP..BTN_SELECT

    /** One emulated system = one XMB column. */
    public static final class Sys {
        public final String id;          // "nes" | "snes" | "gba"
        public final String name;        // column label
        public final String coreLib;     // file name inside nativeLibraryDir
        public final String[] exts;      // raw rom extensions accepted (zip also accepted)
        public final String[] romDirs;   // scanned in order, all that exist are merged

        Sys(String id, String name, String coreLib, String[] exts, String[] romDirs) {
            this.id = id; this.name = name; this.coreLib = coreLib; this.exts = exts; this.romDirs = romDirs;
        }

        public boolean acceptsRaw(String lowerName) {
            for (String e : exts) if (lowerName.endsWith("." + e)) return true;
            return false;
        }
    }

    public static final Sys NES = new Sys("nes", "NES", "libcore_fceumm.so",
            new String[] {"nes", "fds", "unf", "unif"},
            new String[] {"/mnt/sdcard/NES", "/mnt/sdcard/roms/nes", "/mnt/sdcard/roms/NES"});
    public static final Sys SNES = new Sys("snes", "SNES", "libcore_snes9x2005.so",
            new String[] {"smc", "sfc", "fig", "swc", "bs"},
            new String[] {"/mnt/sdcard/SNES", "/mnt/sdcard/roms/snes", "/mnt/sdcard/roms/SNES"});
    public static final Sys GBA = new Sys("gba", "GBA", "libcore_gpsp.so",
            new String[] {"gba", "agb", "bin"},
            new String[] {"/mnt/sdcard/GBA", "/mnt/sdcard/roms/gba", "/mnt/sdcard/roms/GBA"});

    public static final Sys[] SYSTEMS = {NES, SNES, GBA};

    public static Sys sysById(String id) {
        for (Sys s : SYSTEMS) if (s.id.equals(id)) return s;
        return null;
    }

    /** "dir/Some Game (U).zip" -> "Some Game (U)" : key for saves/states. */
    public static String baseName(String romPath) {
        String n = new File(romPath).getName();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    public static File autoStateFile(String romPath) {
        return new File(STATES_DIR, baseName(romPath) + ".auto");
    }

    public static File stateFile(String romPath) {
        return new File(STATES_DIR, baseName(romPath) + ".state");
    }

    public static File sramFile(String romPath) {
        return new File(SAVES_DIR, baseName(romPath) + ".srm");
    }

    public static void ensureDirs() {
        ROOT.mkdirs(); SYSTEM_DIR.mkdirs(); SAVES_DIR.mkdirs(); STATES_DIR.mkdirs();
    }
}
