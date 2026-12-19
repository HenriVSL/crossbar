package org.crossbar.launcher;

import java.util.ArrayList;

/** One row of an XMB column (a setting, a game, an app). Plain data, no logic. */
final class XmbItem {
    final int glyph;        // XmbGlyphs.*
    final int action;       // HomeActivity / XmbSettings action id
    String label;           // main text
    String sub;             // dim second line, shown for the selected row (may be null)
    String value;           // right-aligned value (may be null)
    Object data;            // rom path, Intent, ...
    float level = -1;       // 0..1 draws a small bar next to the value
    int swatch;             // != 0: color dot next to the value
    int subColor;           // != 0: rgb of the subtitle (warnings)
    boolean adjustable;     // left/right changes the value instead of the column
    String letter;          // app tiles: initial drawn in the glyph
    String disp;            // label ellipsized to fit (computed lazily by XmbView)
    String key;             // sort key / extra data

    XmbItem(int glyph, int action, String label, String sub, Object data) {
        this.glyph = glyph; this.action = action; this.label = label; this.sub = sub; this.data = data;
    }

    void setLabel(String l) { label = l; disp = null; }

    /** A category = one column with its own selection and scroll animation. */
    static final class Column {
        final String id, label;
        final int glyph;
        ArrayList<XmbItem> items = new ArrayList<XmbItem>();
        int sel;
        float from;          // scroll animation start position
        long t0 = -1;        // animation start time, -1 = idle

        Column(String id, String label, int glyph) { this.id = id; this.label = label; this.glyph = glyph; }

        XmbItem current() { return items.isEmpty() ? null : items.get(Math.min(sel, items.size() - 1)); }
    }
}
