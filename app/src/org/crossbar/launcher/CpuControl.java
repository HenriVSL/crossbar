package org.crossbar.launcher;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;

/**
 * CPU max speed / governor (LuPuS kernel). Reads sysfs directly (world-readable); writes through a
 * root shell (exec "su", commands on stdin - never `su -c`) and persists them in CONF, which
 * /system/etc/init.d/99crossbar-cpu applies 60 s after boot (with an unstable-boot fallback).
 */
final class CpuControl {
    static final String DIR = "/sys/devices/system/cpu/cpu0/cpufreq/";
    static final String CONF = "/data/local/crossbar-cpu.conf";
    static final int STOCK = 1017600, WARN_ABOVE = 1209600;
    static final int[] STEPS = {921600, 1017600, 1113600, 1209600, 1305600, 1401600, 1516800, 1612800};
    static final String DEFAULT_GOV = "intellidemand2";
    static final String[] GOVS = {"intellidemand2", "ondemand", "interactive", "conservative", "smartassV2",
            "performance", "powersave"};
    static final String[] GOV_INFO = {"ROM default, balanced", "Classic on-demand scaling", "Ramps up fast on input",
            "Ramps up slowly, saves battery", "Responsive, battery friendly", "Always at max speed (warm, hungry)",
            "Always at min speed"};

    private CpuControl() {}

    static String read(String name) {
        byte[] b = new byte[64];
        FileInputStream in = null;
        try {
            in = new FileInputStream(DIR + name);
            int n = in.read(b);
            return n > 0 ? new String(b, 0, n).trim() : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }

    static int readKHz(String name) {
        try { return Integer.parseInt(read(name)); } catch (Exception e) { return -1; }
    }

    /** Index of the step closest to kHz. */
    static int stepIndex(int khz) {
        int best = 1;
        for (int i = 0; i < STEPS.length; i++) if (Math.abs(STEPS[i] - khz) < Math.abs(STEPS[best] - khz)) best = i;
        return best;
    }

    static int govIndex(String g) {
        for (int i = 0; i < GOVS.length; i++) if (GOVS[i].equals(g)) return i;
        return -1;
    }

    /** True if the boot script gave up on the settings after unstable boots (stat works without root). */
    static boolean wasReset() { return new File(CONF + ".disabled").exists(); }

    /** Apply now and persist (stock + default governor = no config file). Blocking: call off the UI thread. */
    static boolean apply(int khz, String gov) {
        StringBuilder sh = new StringBuilder();
        sh.append("echo ").append(gov).append(" > ").append(DIR).append("scaling_governor\n");
        sh.append("echo ").append(khz).append(" > ").append(DIR).append("scaling_max_freq\n");
        if (khz == STOCK && DEFAULT_GOV.equals(gov)) sh.append("rm -f ").append(CONF).append('\n');
        else sh.append("echo 'MAX=").append(khz).append("\nGOV=").append(gov).append("' > ").append(CONF)
                .append("\nchmod 644 ").append(CONF).append('\n');
        sh.append("rm -f ").append(CONF).append(".disabled\nexit\n");
        try {
            Process p = Runtime.getRuntime().exec("su");
            OutputStream o = p.getOutputStream();
            o.write(sh.toString().getBytes());
            o.flush();
            o.close();
            p.waitFor();
        } catch (Exception e) {
            return false;
        }
        return readKHz("scaling_max_freq") == khz && gov.equals(read("scaling_governor"));
    }
}
