package org.crossbar.launcher;

/** JNI bridge to jni/frontend.c (libcrossbar.so). Only used in the ":emu" process. */
final class Native {
    static { System.loadLibrary("crossbar"); }

    private Native() {}

    static final int OP_SAVE_STATE = 1, OP_LOAD_STATE = 2, OP_RESET = 3, OP_SAVE_SRAM = 4, OP_LOAD_SRAM = 5;
    static final int SCALE_ASPECT = 0, SCALE_STRETCH = 1, SCALE_INTEGER = 2;

    /** dlopen core, retro_init, retro_load_game. opts = {key, value, key, value...}. Returns null or an error. */
    static native String load(String corePath, String romPath, String systemDir, String saveDir, String[] opts);
    /** Start audio + emulation thread. */
    static native void start();
    static native void pause(boolean paused);
    /** Bitmask of RETRO_DEVICE_ID_JOYPAD_* for port 0. */
    static native void setInput(int mask);
    /** Runs a command on the emulation thread between frames (blocks until done). Returns <0 on error. */
    static native int cmd(int op, String path);
    /** Stop thread + audio, retro_unload_game, retro_deinit. */
    static native void quit();
    static native void setVideo(int scale, boolean smooth, float aspect);
    /** Fast-forward: run the core n times per paced frame; audio = keep one frame of sound (else mute). */
    static native void setSpeed(int n, boolean audio);
    /** {emulated fps, drawn fps, core cpu %, core's nominal fps} */
    static native float[] stats();

    // GLSurfaceView renderer (GL thread)
    static native void glInit();
    static native void glResize(int w, int h);
    static native void glDraw();
}
