package org.crossbar.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import java.util.ArrayList;

/**
 * The XMB: horizontal category row, vertical item list of the current column, status
 * corner, side-panel menu. Purely rendering + selection state; HomeActivity drives it.
 * onDraw allocates nothing; it re-invalidates itself only while an animation runs.
 */
final class XmbView extends View {
    interface Host { void onMenuChoice(int action, XmbItem target); }

    private static final int DUR = 140, MENU_DUR = 130;
    // layout (px, tuned for 854x480 @ hdpi)
    private static final float CX = 150, CY = 138, CAT_SP = 118, CAT_BIG = 70, CAT_SMALL = 46;
    private static final float SEL_Y = 252, ABOVE_Y = 60, SEL_GAP = 70, SP = 50, LABEL_DX = 44;
    private static final float ICON_BIG = 42, ICON_SMALL = 30, TXT_BIG = 24, TXT_SMALL = 19;
    private static final float MENU_W = 330, MENU_ROW = 48;

    final ArrayList<XmbItem.Column> cols = new ArrayList<XmbItem.Column>();
    private int col;
    private float colFrom;
    private long colT0 = -1;

    private Bitmap bg;
    private int theme, accent;
    private final XmbGlyphs glyphs = new XmbGlyphs();
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Host host;

    // status corner
    private String time = "", date = "", battText = "";
    private int batt = -1, wifi = -1;   // wifi: -1 off, 0 on/not connected, 1..3 signal
    private boolean charging;

    // side menu
    private String menuTitle, menuTitle2;
    private String[] menuLabels;
    private int[] menuActions;
    private XmbItem menuTarget;
    private int menuSel;
    private boolean menuOn;
    private float menuFrom;
    private long menuT0 = -1;

    // transient message
    private String msg;
    private long msgUntil;

    XmbView(Context c, Host host) {
        super(c);
        this.host = host;
        text.setTypeface(Typeface.DEFAULT);
        setFocusable(true);
        setWillNotDraw(false);
    }

    // ---------------------------------------------------------------- state

    void setTheme(int t) {
        t = XmbBackground.norm(t);
        if (t == theme && bg != null) return;
        theme = t;
        accent = XmbBackground.accent(theme);
        if (getWidth() > 0) bg = XmbBackground.render(bg, getWidth(), getHeight(), theme);
        invalidate();
    }

    int theme() { return theme; }
    int col() { return col; }
    XmbItem.Column column() { return cols.get(col); }
    XmbItem current() { return cols.isEmpty() ? null : column().current(); }

    void select(int c, int item) {
        col = clamp(c, 0, cols.size() - 1);
        colT0 = -1;
        XmbItem.Column k = column();
        k.sel = clamp(item, 0, k.items.size() - 1);
        k.t0 = -1;
        invalidate();
    }

    boolean moveCol(int d) {
        int n = clamp(col + d, 0, cols.size() - 1);
        if (n == col) return false;
        long now = SystemClock.uptimeMillis();
        colFrom = colPos(now);
        colT0 = now;
        col = n;
        invalidate();
        return true;
    }

    boolean moveItem(int d) {
        XmbItem.Column k = column();
        int n = clamp(k.sel + d, 0, k.items.size() - 1);
        if (n == k.sel) return false;
        long now = SystemClock.uptimeMillis();
        k.from = itemPos(k, now);
        k.t0 = now;
        k.sel = n;
        invalidate();
        return true;
    }

    /** Call after replacing a column's items (selection is clamped, labels re-fitted). */
    void itemsChanged(XmbItem.Column k) {
        k.sel = clamp(k.sel, 0, k.items.size() - 1);
        k.t0 = -1;
        invalidate();
    }

    void setStatus(String time, String date) { this.time = time; this.date = date; invalidate(); }

    void setBattery(int level, boolean charging) {
        if (level == batt && charging == this.charging) return;
        batt = level; this.charging = charging; battText = level < 0 ? "" : level + "%";
        invalidate();
    }

    void setWifi(int w) { if (w != wifi) { wifi = w; invalidate(); } }

    void flash(String m) {
        msg = m;
        msgUntil = SystemClock.uptimeMillis() + 1800;
        invalidate();
    }

    // ---------------------------------------------------------------- menu

    void showMenu(String title, String[] labels, int[] actions, XmbItem target, int sel) {
        menuTitle = title; menuTitle2 = null; menuLabels = labels;
        if (title != null) {   // wrap the title onto at most two lines (allocation only here)
            text.setTextSize(15);
            float avail = MENU_W - 34 - 20;
            int n = text.breakText(title, true, avail, null);
            if (n < title.length()) {
                int sp = title.lastIndexOf(' ', n);
                if (sp > 0) n = sp;
                menuTitle = title.substring(0, n);
                menuTitle2 = TextUtils.ellipsize(title.substring(n).trim(), text, avail, TextUtils.TruncateAt.END).toString();
            }
        } menuActions = actions; menuTarget = target;
        menuSel = clamp(sel, 0, labels.length - 1);
        if (!menuOn) {
            long now = SystemClock.uptimeMillis();
            menuFrom = menuPos(now);
            menuT0 = now;
            menuOn = true;
        }
        invalidate();
    }

    boolean menuShown() { return menuOn; }

    void menuMove(int d) {
        int n = clamp(menuSel + d, 0, menuLabels.length - 1);
        if (n != menuSel) { menuSel = n; invalidate(); }
    }

    void closeMenu() {
        if (!menuOn) return;
        long now = SystemClock.uptimeMillis();
        menuFrom = menuPos(now);
        menuT0 = now;
        menuOn = false;
        invalidate();
    }

    void menuChoose() {
        if (!menuOn) return;
        int a = menuActions[menuSel];
        XmbItem t = menuTarget;
        closeMenu();
        host.onMenuChoice(a, t);
    }

    // ---------------------------------------------------------------- animation

    private static float ease(float from, float to, long t0, long now, int dur) {
        if (t0 < 0) return to;
        float t = (now - t0) / (float) dur;
        if (t >= 1) return to;
        float e = 1 - t;
        return from + (to - from) * (1 - e * e * e);
    }

    private float colPos(long now) {
        float p = ease(colFrom, col, colT0, now, DUR);
        if (p == col) colT0 = -1;
        return p;
    }

    private static float itemPos(XmbItem.Column k, long now) {
        float p = ease(k.from, k.sel, k.t0, now, DUR);
        if (p == k.sel) k.t0 = -1;
        return p;
    }

    private float menuPos(long now) {
        float to = menuOn ? 1 : 0;
        float p = ease(menuFrom, to, menuT0, now, MENU_DUR);
        if (p == to) menuT0 = -1;
        return p;
    }

    private static float itemY(float d) {
        if (d >= 1) return SEL_Y + SEL_GAP + (d - 1) * SP;
        if (d >= 0) return SEL_Y + d * SEL_GAP;
        if (d >= -1) return SEL_Y + d * (SEL_Y - ABOVE_Y);
        return ABOVE_Y + (d + 1) * SP;
    }

    // ---------------------------------------------------------------- drawing

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        bg = XmbBackground.render(bg, w, h, theme);
        for (XmbItem.Column k : cols) for (XmbItem it : k.items) it.disp = null;
    }

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        int w = getWidth();
        if (bg != null) c.drawBitmap(bg, 0, 0, null); else c.drawColor(0xff000000);
        if (cols.isEmpty()) return;

        float cp = colPos(now);
        boolean anim = colT0 >= 0;

        // category icons
        for (int i = 0; i < cols.size(); i++) {
            float dx = i - cp, x = CX + dx * CAT_SP;
            if (x < -CAT_BIG || x > w + CAT_BIG) continue;
            float s = Math.max(0, 1 - Math.abs(dx));
            gp.setColor(argb(lerp(0.5f, 1f, s), 0xffffff));
            glyphs.draw(c, cols.get(i).glyph, x, CY, lerp(CAT_SMALL, CAT_BIG, s), gp);
            if (s > 0) {
                text.setTextAlign(Paint.Align.CENTER);
                text.setTextSize(19);
                text.setColor(argb(s, 0xffffff));
                c.drawText(cols.get(i).label, x, CY + CAT_BIG / 2 + 26, text);
            }
        }

        // item lists of the (at most two) columns near the current position
        for (int i = 0; i < cols.size(); i++) {
            float dx = i - cp;
            if (Math.abs(dx) >= 1) continue;
            XmbItem.Column k = cols.get(i);
            float p = itemPos(k, now);
            if (k.t0 >= 0) anim = true;
            drawItems(c, k, p, dx * CAT_SP, 1 - Math.abs(dx), w);
        }

        drawStatus(c, w);

        float mp = menuPos(now);
        if (menuT0 >= 0) anim = true;
        if (mp > 0) drawMenu(c, mp, w);

        if (msg != null) {
            if (now < msgUntil) {
                text.setTextSize(17);
                text.setTextAlign(Paint.Align.CENTER);
                float tw = text.measureText(msg) / 2 + 22, y = getHeight() - 40;
                rect.set(w / 2f - tw, y - 20, w / 2f + tw, y + 20);
                gp.setColor(0xc0000000);
                c.drawRoundRect(rect, 20, 20, gp);
                text.setColor(0xffffffff);
                c.drawText(msg, w / 2f, y + 6, text);
                postInvalidateDelayed(msgUntil - now + 5);
            } else msg = null;
        }
        if (anim) invalidate();
    }

    private void drawItems(Canvas c, XmbItem.Column k, float p, float ox, float fade, int w) {
        int n = k.items.size();
        int first = Math.max(0, (int) Math.floor(p) - 3), last = Math.min(n - 1, (int) p + 6);
        float ix = CX + ox, lx = ix + LABEL_DX, right = w - 34 + ox;
        for (int j = first; j <= last; j++) {
            XmbItem it = k.items.get(j);
            float d = j - p, y = itemY(d);
            if (y < -30 || y > getHeight() + 30) continue;
            float s = Math.max(0, 1 - Math.abs(d));
            float a = fade * (d < 0 ? lerp(0.45f, 1, s) : lerp(0.7f, 1, s));
            if (y < CY + 30 && d < -0.5f) a *= 0.85f;

            float isz = lerp(ICON_SMALL, ICON_BIG, s);
            gp.setColor(argb(a, 0xffffff));
            glyphs.draw(c, it.glyph, ix, y, isz, gp);
            if (it.letter != null) {
                text.setTextAlign(Paint.Align.CENTER);
                text.setTextSize(Math.round(isz * 0.45f));
                text.setColor(argb(a, 0xffffff));
                c.drawText(it.letter, ix, y + isz * 0.16f, text);
            }

            if (it.disp == null) fit(it, w);
            boolean sub = it.sub != null && s > 0.01f;
            float base = y + 8 - (sub ? 11 * s : 0);
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(Math.round(lerp(TXT_SMALL, TXT_BIG, s)));
            text.setColor(argb(a, 0xffffff));
            c.drawText(it.disp, lx, base, text);
            if (sub) {
                text.setTextSize(15);
                text.setColor(it.subColor != 0 ? argb(a * s * 0.9f, it.subColor) : argb(a * s * 0.68f, 0xffffff));
                c.drawText(it.sub, lx, base + 22, text);
            }

            if (it.value != null && d > -0.6f) {   // rows above the category row show no value
                text.setTextAlign(Paint.Align.RIGHT);
                text.setTextSize(17);
                text.setColor(argb(a * lerp(0.6f, 0.95f, s), 0xffffff));
                float vx = right;
                boolean arrows = it.adjustable && s > 0.5f;
                if (arrows) {
                    gp.setColor(argb(a * (s - 0.5f) * 1.6f, 0xffffff));
                    glyphs.draw(c, XmbGlyphs.ARROW_R, vx - 6, base - 6, 13, gp);
                    vx -= 20;
                }
                c.drawText(it.value, vx, base, text);
                float vw = text.measureText(it.value);
                float lx2 = vx - vw - 10;
                if (it.swatch != 0) {
                    gp.setColor(it.swatch);
                    gp.setAlpha((int) (255 * a));
                    c.drawCircle(lx2 - 7, base - 6, 7, gp);
                    lx2 -= 22;
                }
                if (it.level >= 0) {
                    float bw = 90, bh = 4, by = base - 7;
                    gp.setColor(argb(a * 0.25f, 0xffffff));
                    c.drawRect(lx2 - bw, by, lx2, by + bh, gp);
                    gp.setColor(argb(a * 0.9f, 0xffffff));
                    c.drawRect(lx2 - bw, by, lx2 - bw + bw * Math.min(1, it.level), by + bh, gp);
                    lx2 -= bw + 12;
                }
                if (arrows) {
                    gp.setColor(argb(a * (s - 0.5f) * 1.6f, 0xffffff));
                    glyphs.draw(c, XmbGlyphs.ARROW_L, lx2 - 2, base - 6, 13, gp);
                }
            }
        }
    }

    /** Ellipsize the label once so it never runs into the value column. */
    private void fit(XmbItem it, int w) {
        text.setTextSize(TXT_BIG);
        float avail = w - (CX + LABEL_DX) - 34 - (it.value != null ? 220 : 0);
        it.disp = TextUtils.ellipsize(it.label, text, avail, TextUtils.TruncateAt.END).toString();
    }

    private void drawStatus(Canvas c, int w) {
        float y = 34, x = w - 24;
        text.setTextAlign(Paint.Align.RIGHT);
        if (batt >= 0) {
            text.setTextSize(16);
            text.setColor(0xddffffff);
            c.drawText(battText, x, y, text);
            x -= text.measureText(battText) + 6;
            // battery body + level
            float bw = 26, bh = 13, top = y - 12;
            gp.setStyle(Paint.Style.STROKE);
            gp.setStrokeWidth(1.6f);
            gp.setColor(0xddffffff);
            rect.set(x - bw - 3, top, x - 3, top + bh);
            c.drawRoundRect(rect, 2.5f, 2.5f, gp);
            gp.setStyle(Paint.Style.FILL);
            c.drawRect(x - 3, top + 4, x, top + bh - 4, gp);
            int lc = batt <= 15 && !charging ? 0xffff5a4a : 0xddffffff;
            gp.setColor(lc);
            c.drawRect(x - bw - 0.5f, top + 2.5f, x - bw - 0.5f + (bw - 5) * batt / 100f, top + bh - 2.5f, gp);
            x -= bw + 6;
            if (charging) {
                gp.setColor(0xffffe066);
                glyphs.draw(c, XmbGlyphs.BOLT, x - 6, top + bh / 2, 16, gp);
                x -= 14;
            }
            x -= 12;
        }
        if (wifi >= 0) {
            float sz = 22, cx = x - sz / 2, cy = y - 7;
            gp.setColor(wifi > 0 ? 0xddffffff : 0x66ffffff);
            glyphs.draw(c, XmbGlyphs.WIFI, cx, cy, sz, gp);
            x -= sz + 14;
        }
        text.setTextSize(21);
        text.setColor(0xffffffff);
        c.drawText(time, x, y + 1, text);
        x -= text.measureText(time) + 10;
        text.setTextSize(16);
        text.setColor(0xaaffffff);
        c.drawText(date, x, y, text);
    }

    private void drawMenu(Canvas c, float o, int w) {
        int h = getHeight();
        gp.setColor(argb(o * 0.45f, 0));
        c.drawRect(0, 0, w, h, gp);
        float x0 = w - MENU_W * o;
        gp.setColor(argb(o * 0.74f, 0x05070c));
        c.drawRect(x0, 0, w, h, gp);
        gp.setColor(argb(o * 0.25f, 0xffffff));
        c.drawRect(x0, 0, x0 + 1.5f, h, gp);

        int n = menuLabels.length;
        float top = h / 2f - n * MENU_ROW / 2f + 14;
        float tx = x0 + 34;
        if (menuTitle != null) {
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(15);
            text.setColor(argb(o * 0.6f, 0xffffff));
            float ty = menuTitle2 != null ? top - 50 : top - 30;
            c.drawText(menuTitle, tx, ty, text);
            if (menuTitle2 != null) c.drawText(menuTitle2, tx, ty + 20, text);
        }
        for (int i = 0; i < n; i++) {
            float cy = top + i * MENU_ROW + MENU_ROW / 2;
            boolean sel = i == menuSel;
            if (sel) {
                gp.setColor(argb(o * 0.16f, 0xffffff));
                c.drawRect(x0 + 1.5f, cy - MENU_ROW / 2 + 3, w, cy + MENU_ROW / 2 - 3, gp);
                gp.setColor(accent);
                gp.setAlpha((int) (255 * o));
                c.drawRect(x0 + 1.5f, cy - MENU_ROW / 2 + 3, x0 + 5.5f, cy + MENU_ROW / 2 - 3, gp);
            }
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(sel ? 21 : 20);
            text.setColor(argb(o * (sel ? 1f : 0.62f), 0xffffff));
            c.drawText(menuLabels[i], tx, cy + 7, text);
        }
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }
    private static int argb(float a, int rgb) {
        int ai = (int) (a * 255 + 0.5f);
        return ((ai < 0 ? 0 : ai > 255 ? 255 : ai) << 24) | (rgb & 0xffffff);
    }
}
