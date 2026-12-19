package org.crossbar.launcher;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** ROM discovery + title cleanup for one system column. */
final class RomLibrary {
    final Config.Sys sys;
    private final long[] stamps;
    private long statesStamp = -2;

    RomLibrary(Config.Sys sys) {
        this.sys = sys;
        stamps = new long[sys.romDirs.length];
        java.util.Arrays.fill(stamps, -2);
    }

    /** True if any rom dir appeared, vanished or changed since the last scan (cheap: one stat per dir). */
    boolean dirsChanged() {
        for (int i = 0; i < stamps.length; i++) if (new File(sys.romDirs[i]).lastModified() != stamps[i]) return true;
        return false;
    }

    /** True if the states dir changed (resume points added/removed) since last call. */
    boolean statesChanged() {
        long m = Config.STATES_DIR.lastModified();
        if (m == statesStamp) return false;
        statesStamp = m;
        return true;
    }

    ArrayList<XmbItem> scan() {
        ArrayList<XmbItem> out = new ArrayList<XmbItem>();
        HashSet<String> seen = new HashSet<String>();   // vfat is case-insensitive: roms/nes == roms/NES
        for (int i = 0; i < stamps.length; i++) {
            File dir = new File(sys.romDirs[i]);
            stamps[i] = dir.lastModified();
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                String n = f.getName(), lower = n.toLowerCase(Locale.US);
                if (n.startsWith(".") || !(lower.endsWith(".zip") || sys.acceptsRaw(lower))) continue;
                if (!seen.add(lower) || !f.isFile()) continue;
                String[] t = cleanTitle(n);
                XmbItem it = new XmbItem(XmbGlyphs.CART, HomeActivity.A_GAME, t[0], null, f.getPath());
                it.key = t[1];
                out.add(it);
            }
        }
        Collections.sort(out, new Comparator<XmbItem>() {
            @Override public int compare(XmbItem a, XmbItem b) { return a.label.compareToIgnoreCase(b.label); }
        });
        statesStamp = Config.STATES_DIR.lastModified();
        for (XmbItem it : out) refreshSub(it);
        if (out.isEmpty()) {
            StringBuilder ext = new StringBuilder();
            for (String e : sys.exts) ext.append('.').append(e).append(' ');
            out.add(new XmbItem(XmbGlyphs.INFO, 0, "No games found",
                    "Copy " + ext + ".zip files to " + sys.romDirs[0], null));
        }
        return out;
    }

    /** Subtitle: "Region · Resume point". */
    static void refreshSub(XmbItem it) {
        if (it.action != HomeActivity.A_GAME) return;
        boolean resume = Config.autoStateFile((String) it.data).exists();
        String region = it.key;
        it.sub = resume ? (region != null ? region + "  ·  Resume point" : "Resume point") : region;
    }

    private static final Pattern NUMBER = Pattern.compile("^\\d+\\s*-\\s*");
    private static final Pattern GROUP = Pattern.compile("[(\\[]([^)\\]]*)[)\\]]");
    private static final Pattern THE = Pattern.compile("^(.*?), (The|A|An)( - .*)?$");
    private static final String[] REGION_WORDS = {"USA", "Europe", "Japan", "World", "France", "Germany", "Spain",
            "Italy", "Korea", "Australia", "Brazil", "China", "Asia", "Netherlands", "Sweden", "Canada", "UK"};
    private static final String CODES = "UEJWFGSIKCABH";

    /** "0123 - Metroid - Fusion (U)(GBANow).zip" -> {"Metroid - Fusion", "USA"} */
    static String[] cleanTitle(String file) {
        String n = file;
        int dot = n.lastIndexOf('.');
        if (dot > 0 && n.length() - dot <= 5) n = n.substring(0, dot);
        n = NUMBER.matcher(n.replace('_', ' ')).replaceFirst("");
        String region = null;
        Matcher m = GROUP.matcher(n);
        while (region == null && m.find()) region = region(m.group(1).trim());
        int cut = n.length();
        int p1 = n.indexOf('('), p2 = n.indexOf('[');
        if (p1 > 0) cut = p1;
        if (p2 > 0 && p2 < cut) cut = p2;
        String title = n.substring(0, cut).trim();
        if (title.length() == 0) title = n.trim();
        Matcher t = THE.matcher(title);
        if (t.matches()) title = t.group(2) + " " + t.group(1) + (t.group(3) != null ? t.group(3) : "");
        return new String[] {title, region};
    }

    private static String region(String g) {
        for (String w : REGION_WORDS) if (w.equals(g)) return g;
        if (g.length() > 0 && g.length() <= 3 && g.equals(g.toUpperCase(Locale.US))) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < g.length(); i++) {
                int k = CODES.indexOf(g.charAt(i));
                if (k < 0) return null;
                String[] names = {"USA", "Europe", "Japan", "World", "France", "Germany", "Spain", "Italy",
                        "Korea", "China", "Australia", "Brazil", "Netherlands"};
                if (sb.length() > 0) sb.append(", ");
                sb.append(names[k]);
            }
            return sb.toString();
        }
        for (String part : g.split(",")) {
            boolean ok = false;
            for (String w : REGION_WORDS) if (w.equals(part.trim())) ok = true;
            if (!ok) return null;
        }
        return g;
    }
}
