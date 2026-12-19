package org.crossbar.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * Overlay drawn above the game: in-game menu (one page of rows at a time, scrolls), FPS counter,
 * fast-forward indicator and short messages. EmuActivity fills the rows and handles the actions.
 */
final class EmuMenu extends View {
    interface Listener {
        /** dir: 0 = Cross (activate), -1/+1 = Left/Right on a row that cycles. */
        void onMenuItem(int row, int dir);
        /** Circle/Back (close = false) or Menu/PS (close = true). */
        void onMenuBack(boolean close);
    }

    boolean open;
    int sel;
    String[] labels = new String[0], values = new String[0];
    boolean[] disabled = new boolean[0], cycles = new boolean[0];
    String fps, speed;   // overlay texts (null = hidden)
    private String title, subtitle, msg;
    private int top;
    private long msgUntil;
    private final Listener listener;
    private final float dp;
    private final Paint dim = new Paint(), panel = new Paint(), border = new Paint(), hl = new Paint(),
            text = new Paint(), small = new Paint(), big = new Paint(), glyph = new Paint();
    private final RectF r = new RectF();
    private final Path path = new Path();

    EmuMenu(Context c, String title, Listener l) {
        super(c);
        this.title = title;
        listener = l;
        dp = c.getResources().getDisplayMetrics().density;
        dim.setColor(0x99000000);
        panel.setColor(0xE8101420);
        panel.setAntiAlias(true);
        border.setColor(0x40FFFFFF);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(dp);
        border.setAntiAlias(true);
        hl.setAntiAlias(true);
        hl.setColor(0xFF2F6FD6);
        glyph.setAntiAlias(true);
        for (Paint p : new Paint[] {text, small, big}) {
            p.setAntiAlias(true);
            p.setColor(0xFFFFFFFF);
            p.setTypeface(Typeface.DEFAULT);
        }
        text.setTextSize(17 * dp);
        small.setTextSize(12 * dp);
        big.setTextSize(19 * dp);
        big.setTypeface(Typeface.DEFAULT_BOLD);
        text.setShadowLayer(2 * dp, 0, dp, 0xFF000000);
        small.setShadowLayer(2 * dp, 0, dp, 0xFF000000);
    }

    /** New page: rows start unselected values; caller fills values/disabled/cycles. */
    void setPage(String subtitle, String[] labels, int sel) {
        this.subtitle = subtitle;
        this.labels = labels;
        values = new String[labels.length];
        disabled = new boolean[labels.length];
        cycles = new boolean[labels.length];
        this.sel = sel;
        top = 0;
        invalidate();
    }

    void message(String m) {
        msg = m;
        msgUntil = System.currentTimeMillis() + 2000;
        invalidate();
        postDelayed(new Runnable() { public void run() { invalidate(); } }, 2050);
    }

    /** Menu navigation with a Config.BTN_* button (key down). */
    void button(int b) {
        int n = labels.length;
        switch (b) {
            case Config.BTN_UP: sel = (sel + n - 1) % n; break;
            case Config.BTN_DOWN: sel = (sel + 1) % n; break;
            case Config.BTN_LEFT: case Config.BTN_RIGHT:
                if (cycles[sel] && !disabled[sel]) listener.onMenuItem(sel, b == Config.BTN_LEFT ? -1 : 1);
                break;
            case Config.BTN_CROSS: case Config.BTN_START:
                if (!disabled[sel]) listener.onMenuItem(sel, 0);
                break;
            case Config.BTN_CIRCLE: case Config.BTN_BACK: listener.onMenuBack(false); break;
            case Config.BTN_MENU: listener.onMenuBack(true); break;
            default: return;
        }
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (!open && fps != null) {
            small.setTextAlign(Paint.Align.LEFT);
            c.drawText(fps, 8 * dp, 18 * dp, small);
        }
        if (!open && speed != null) drawSpeed(c, w);
        if (open) drawMenu(c, w, h);
        if (msg != null && System.currentTimeMillis() < msgUntil) {
            text.setTextAlign(Paint.Align.CENTER);
            text.setColor(0xFFFFFFFF);
            float tw = text.measureText(msg) + 28 * dp, y = h - 30 * dp;
            r.set((w - tw) / 2, y - 22 * dp, (w + tw) / 2, y + 10 * dp);
            c.drawRoundRect(r, 6 * dp, 6 * dp, panel);
            c.drawText(msg, w / 2f, y, text);
        }
    }

    /** "▶▶ 3x" pill in the top right corner (triangles drawn as paths: not every glyph is in the 2.3 fonts). */
    private void drawSpeed(Canvas c, int w) {
        small.setTextAlign(Paint.Align.LEFT);
        float tw = small.measureText(speed), th = 9 * dp, gw = 2 * th * 0.8f + 4 * dp;
        float right = w - 8 * dp, left = right - (tw + gw + 20 * dp), y0 = 6 * dp, y1 = y0 + 22 * dp;
        r.set(left, y0, right, y1);
        panel.setAlpha(0xB0);
        c.drawRoundRect(r, 11 * dp, 11 * dp, panel);
        panel.setAlpha(0xE8);
        float cy = (y0 + y1) / 2, x = left + 9 * dp;
        glyph.setColor(0xFFFFFFFF);
        for (int i = 0; i < 2; i++, x += th * 0.8f) {
            path.reset();
            path.moveTo(x, cy - th / 2);
            path.lineTo(x + th * 0.8f, cy);
            path.lineTo(x, cy + th / 2);
            path.close();
            c.drawPath(path, glyph);
        }
        c.drawText(speed, x + 4 * dp, cy + 4.5f * dp, small);
    }

    private void drawMenu(Canvas c, int w, int h) {
        c.drawRect(0, 0, w, h, dim);
        int n = labels.length;
        float rowH = 25 * dp, head = 62 * dp, foot = 34 * dp, pw = 300 * dp;
        int vis = Math.max(1, Math.min(n, (int) ((h - 16 * dp - head - foot) / rowH)));
        if (sel < top) top = sel;
        if (sel >= top + vis) top = sel - vis + 1;
        if (top > n - vis) top = Math.max(0, n - vis);
        float ph = head + vis * rowH + foot, px = (w - pw) / 2, py = (h - ph) / 2;
        r.set(px, py, px + pw, py + ph);
        c.drawRoundRect(r, 8 * dp, 8 * dp, panel);
        c.drawRoundRect(r, 8 * dp, 8 * dp, border);
        float tx = px + 18 * dp;
        big.setTextAlign(Paint.Align.LEFT);
        c.drawText(ellipsize(title, big, pw - 36 * dp), tx, py + 30 * dp, big);
        small.setTextAlign(Paint.Align.LEFT);
        small.setColor(0xFF8FA3C0);
        c.drawText(subtitle, tx, py + 48 * dp, small);
        for (int k = 0; k < vis; k++) {
            int i = top + k;
            float y = py + head + k * rowH, base = y + rowH / 2 + 6 * dp;
            if (i == sel) {
                r.set(px + 8 * dp, y, px + pw - 8 * dp, y + rowH);
                c.drawRoundRect(r, 4 * dp, 4 * dp, hl);
            }
            text.setColor(disabled[i] ? 0xFF6A7280 : 0xFFFFFFFF);
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText(labels[i], tx, base, text);
            if (values[i] != null) {
                boolean arrows = i == sel && cycles[i] && !disabled[i];
                text.setTextAlign(Paint.Align.RIGHT);
                text.setColor(i == sel ? 0xFFFFFFFF : disabled[i] ? 0xFF6A7280 : 0xFFB8C4D6);
                c.drawText(arrows ? "‹ " + values[i] + " ›" : values[i], px + pw - 18 * dp, base, text);
            }
        }
        // scroll hints
        glyph.setColor(0xFF8FA3C0);
        float ax = px + pw - 22 * dp, s = 5 * dp;
        if (top > 0) triangle(c, ax, py + head - 6 * dp, s, true);
        if (top + vis < n) triangle(c, ax, py + head + vis * rowH + 8 * dp, s, false);
        small.setTextAlign(Paint.Align.CENTER);
        c.drawText("✕ Select    ○ Back", px + pw / 2, py + ph - 12 * dp, small);
        small.setColor(0xFFFFFFFF);
    }

    private void triangle(Canvas c, float x, float y, float s, boolean up) {
        path.reset();
        path.moveTo(x - s, up ? y : y - s);
        path.lineTo(x + s, up ? y : y - s);
        path.lineTo(x, up ? y - s : y);
        path.close();
        c.drawPath(path, glyph);
    }

    private static String ellipsize(String s, Paint p, float max) {
        if (p.measureText(s) <= max) return s;
        int n = p.breakText(s, true, max - p.measureText("…"), null);
        return s.substring(0, n) + "…";
    }
}
