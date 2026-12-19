package org.crossbar.launcher;

import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * Vector icons, built once in a 1x1 unit box and drawn scaled. Each glyph has an optional
 * fill path and an optional stroke path (stroke width in unit coordinates).
 */
final class XmbGlyphs {
    static final int GEAR = 0, NES = 1, SNES = 2, GBA = 3, APPS = 4, WIFI = 5, BT = 6, SUN = 7, SPEAKER = 8,
            BATTERY = 9, SD = 10, CHIP = 11, RAM = 12, CLOCK = 13, THEME = 14, SCREEN = 15, FILTER = 16,
            RESUME = 17, FPS = 18, POWER = 19, REBOOT = 20, CART = 21, TILE = 22, INFO = 23, ARROW_L = 24,
            ARROW_R = 25, BOLT = 26, LINK = 27, STORAGE = 28, TUNE = 29, COUNT = 30;

    private static final float SW = 0.075f;
    private final Path[] fill = new Path[COUNT], stroke = new Path[COUNT];
    private final RectF r = new RectF();

    XmbGlyphs() {
        // gear: 8 teeth + body, hole wound the other way (WINDING fill)
        Path g = f(GEAR);
        Matrix m = new Matrix();
        for (int i = 0; i < 8; i++) {
            Path t = new Path();
            t.addRect(0.43f, 0.08f, 0.57f, 0.3f, Path.Direction.CW);
            m.setRotate(i * 45, 0.5f, 0.5f);
            t.transform(m);
            g.addPath(t);
        }
        g.addCircle(0.5f, 0.5f, 0.3f, Path.Direction.CW);
        g.addCircle(0.5f, 0.5f, 0.12f, Path.Direction.CCW);

        // NES: square-cornered pad, d-pad, select/start, two buttons
        rr(s(NES), 0.04f, 0.27f, 0.96f, 0.73f, 0.05f);
        dpad(f(NES), 0.23f, 0.5f, 0.2f);
        f(NES).addRect(0.40f, 0.55f, 0.47f, 0.59f, Path.Direction.CW);
        f(NES).addRect(0.51f, 0.55f, 0.58f, 0.59f, Path.Direction.CW);
        f(NES).addCircle(0.70f, 0.56f, 0.055f, Path.Direction.CW);
        f(NES).addCircle(0.84f, 0.56f, 0.055f, Path.Direction.CW);

        // SNES: dog-bone capsule, d-pad, diamond of four buttons
        rr(s(SNES), 0.03f, 0.27f, 0.97f, 0.73f, 0.23f);
        dpad(f(SNES), 0.26f, 0.5f, 0.2f);
        Path sn = f(SNES);
        sn.addCircle(0.74f, 0.40f, 0.045f, Path.Direction.CW);
        sn.addCircle(0.74f, 0.60f, 0.045f, Path.Direction.CW);
        sn.addCircle(0.64f, 0.50f, 0.045f, Path.Direction.CW);
        sn.addCircle(0.84f, 0.50f, 0.045f, Path.Direction.CW);

        // GBA: wide handheld with screen
        rr(s(GBA), 0.03f, 0.25f, 0.97f, 0.75f, 0.15f);
        rr(s(GBA), 0.31f, 0.34f, 0.69f, 0.66f, 0.02f);
        dpad(f(GBA), 0.17f, 0.5f, 0.15f);
        f(GBA).addCircle(0.80f, 0.53f, 0.04f, Path.Direction.CW);
        f(GBA).addCircle(0.88f, 0.45f, 0.04f, Path.Direction.CW);

        // apps: 3x3 grid
        for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++) {
            float l = 0.1f + x * 0.29f, t = 0.1f + y * 0.29f;
            rr(f(APPS), l, t, l + 0.22f, t + 0.22f, 0.05f);
        }

        // wifi: three arcs + dot
        for (int i = 1; i <= 3; i++) arc(s(WIFI), 0.5f, 0.78f, 0.19f * i, -135, 90);
        f(WIFI).addCircle(0.5f, 0.78f, 0.07f, Path.Direction.CW);

        Path b = s(BT);
        b.moveTo(0.28f, 0.32f); b.lineTo(0.7f, 0.68f); b.lineTo(0.5f, 0.86f); b.lineTo(0.5f, 0.14f);
        b.lineTo(0.7f, 0.32f); b.lineTo(0.28f, 0.68f);

        f(SUN).addCircle(0.5f, 0.5f, 0.16f, Path.Direction.CW);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            float c = (float) Math.cos(a), sn2 = (float) Math.sin(a);
            s(SUN).moveTo(0.5f + c * 0.27f, 0.5f + sn2 * 0.27f);
            s(SUN).lineTo(0.5f + c * 0.39f, 0.5f + sn2 * 0.39f);
        }

        Path sp = f(SPEAKER);
        sp.moveTo(0.12f, 0.38f); sp.lineTo(0.28f, 0.38f); sp.lineTo(0.48f, 0.2f); sp.lineTo(0.48f, 0.8f);
        sp.lineTo(0.28f, 0.62f); sp.lineTo(0.12f, 0.62f); sp.close();
        arc(s(SPEAKER), 0.5f, 0.5f, 0.15f, -50, 100);
        arc(s(SPEAKER), 0.5f, 0.5f, 0.3f, -50, 100);

        rr(s(BATTERY), 0.1f, 0.3f, 0.82f, 0.7f, 0.05f);
        f(BATTERY).addRect(0.82f, 0.42f, 0.9f, 0.58f, Path.Direction.CW);
        f(BATTERY).addRect(0.18f, 0.38f, 0.58f, 0.62f, Path.Direction.CW);

        Path sd = s(SD);
        sd.moveTo(0.42f, 0.12f); sd.lineTo(0.74f, 0.12f); sd.lineTo(0.74f, 0.88f); sd.lineTo(0.26f, 0.88f);
        sd.lineTo(0.26f, 0.28f); sd.close();
        for (int i = 0; i < 4; i++) f(SD).addRect(0.4f + i * 0.08f, 0.2f, 0.44f + i * 0.08f, 0.34f, Path.Direction.CW);

        rr(s(CHIP), 0.27f, 0.27f, 0.73f, 0.73f, 0.04f);
        f(CHIP).addRect(0.39f, 0.39f, 0.61f, 0.61f, Path.Direction.CW);
        for (int i = 0; i < 3; i++) {
            float o = 0.36f + i * 0.14f;
            s(CHIP).moveTo(o, 0.1f); s(CHIP).lineTo(o, 0.27f); s(CHIP).moveTo(o, 0.73f); s(CHIP).lineTo(o, 0.9f);
            s(CHIP).moveTo(0.1f, o); s(CHIP).lineTo(0.27f, o); s(CHIP).moveTo(0.73f, o); s(CHIP).lineTo(0.9f, o);
        }

        rr(s(RAM), 0.06f, 0.3f, 0.94f, 0.62f, 0.03f);
        for (int i = 0; i < 3; i++) f(RAM).addRect(0.16f + i * 0.25f, 0.37f, 0.33f + i * 0.25f, 0.55f, Path.Direction.CW);
        for (int i = 0; i < 7; i++) { s(RAM).moveTo(0.16f + i * 0.113f, 0.62f); s(RAM).lineTo(0.16f + i * 0.113f, 0.74f); }

        s(CLOCK).addCircle(0.5f, 0.5f, 0.36f, Path.Direction.CW);
        s(CLOCK).moveTo(0.5f, 0.27f); s(CLOCK).lineTo(0.5f, 0.5f); s(CLOCK).lineTo(0.66f, 0.6f);

        s(THEME).addCircle(0.5f, 0.5f, 0.35f, Path.Direction.CW);
        r.set(0.15f, 0.15f, 0.85f, 0.85f);
        f(THEME).arcTo(r, 90, 180); f(THEME).close();

        rr(s(SCREEN), 0.08f, 0.18f, 0.92f, 0.7f, 0.03f);
        s(SCREEN).moveTo(0.5f, 0.7f); s(SCREEN).lineTo(0.5f, 0.82f);
        s(SCREEN).moveTo(0.3f, 0.84f); s(SCREEN).lineTo(0.7f, 0.84f);

        rr(s(FILTER), 0.1f, 0.18f, 0.9f, 0.82f, 0.08f);
        Path f = s(FILTER);
        f.moveTo(0.2f, 0.6f); f.cubicTo(0.35f, 0.2f, 0.65f, 0.8f, 0.8f, 0.4f);

        s(RESUME).addCircle(0.5f, 0.5f, 0.36f, Path.Direction.CW);
        Path pl = f(RESUME);
        pl.moveTo(0.42f, 0.33f); pl.lineTo(0.68f, 0.5f); pl.lineTo(0.42f, 0.67f); pl.close();

        arc(s(FPS), 0.5f, 0.6f, 0.36f, 180, 180);
        s(FPS).moveTo(0.5f, 0.6f); s(FPS).lineTo(0.7f, 0.38f);
        s(FPS).moveTo(0.14f, 0.6f); s(FPS).lineTo(0.86f, 0.6f);

        arc(s(POWER), 0.5f, 0.54f, 0.32f, -55, 290);
        s(POWER).moveTo(0.5f, 0.1f); s(POWER).lineTo(0.5f, 0.48f);

        arc(s(REBOOT), 0.5f, 0.5f, 0.32f, -30, 300);
        Path ra = f(REBOOT);
        ra.moveTo(0.86f, 0.18f); ra.lineTo(0.86f, 0.44f); ra.lineTo(0.6f, 0.44f); ra.close();

        Path ca = s(CART);
        ca.moveTo(0.2f, 0.12f); ca.lineTo(0.8f, 0.12f); ca.lineTo(0.8f, 0.88f); ca.lineTo(0.3f, 0.88f);
        ca.lineTo(0.2f, 0.78f); ca.close();
        rr(f(CART), 0.31f, 0.24f, 0.69f, 0.56f, 0.03f);
        for (int i = 0; i < 4; i++) f(CART).addRect(0.36f + i * 0.09f, 0.68f, 0.4f + i * 0.09f, 0.8f, Path.Direction.CW);

        rr(s(TILE), 0.1f, 0.1f, 0.9f, 0.9f, 0.2f);

        s(INFO).addCircle(0.5f, 0.5f, 0.36f, Path.Direction.CW);
        f(INFO).addCircle(0.5f, 0.32f, 0.055f, Path.Direction.CW);
        f(INFO).addRect(0.455f, 0.43f, 0.545f, 0.72f, Path.Direction.CW);

        Path al = f(ARROW_L);
        al.moveTo(0.75f, 0.1f); al.lineTo(0.25f, 0.5f); al.lineTo(0.75f, 0.9f); al.close();
        Path ar = f(ARROW_R);
        ar.moveTo(0.25f, 0.1f); ar.lineTo(0.75f, 0.5f); ar.lineTo(0.25f, 0.9f); ar.close();

        Path bo = f(BOLT);
        bo.moveTo(0.58f, 0.04f); bo.lineTo(0.22f, 0.56f); bo.lineTo(0.48f, 0.56f); bo.lineTo(0.42f, 0.96f);
        bo.lineTo(0.78f, 0.44f); bo.lineTo(0.52f, 0.44f); bo.close();

        // storage: database cylinder
        Path st = s(STORAGE);
        r.set(0.2f, 0.14f, 0.8f, 0.34f); st.addOval(r, Path.Direction.CW);
        st.moveTo(0.2f, 0.24f); st.lineTo(0.2f, 0.76f); st.moveTo(0.8f, 0.24f); st.lineTo(0.8f, 0.76f);
        r.set(0.2f, 0.66f, 0.8f, 0.86f); st.addArc(r, 0, 180);
        r.set(0.2f, 0.4f, 0.8f, 0.6f); st.addArc(r, 0, 180);

        // tune: three sliders with knobs
        for (int i = 0; i < 3; i++) {
            float x = 0.24f + i * 0.26f, k = i == 0 ? 0.62f : i == 1 ? 0.34f : 0.54f;
            s(TUNE).moveTo(x, 0.14f); s(TUNE).lineTo(x, 0.86f);
            f(TUNE).addCircle(x, k, 0.09f, Path.Direction.CW);
        }

        // link: box with arrow leaving it
        Path li = s(LINK);
        li.moveTo(0.46f, 0.2f); li.lineTo(0.2f, 0.2f); li.lineTo(0.2f, 0.8f); li.lineTo(0.8f, 0.8f); li.lineTo(0.8f, 0.54f);
        li.moveTo(0.5f, 0.5f); li.lineTo(0.84f, 0.16f);
        li.moveTo(0.58f, 0.16f); li.lineTo(0.84f, 0.16f); li.lineTo(0.84f, 0.42f);
    }

    private Path f(int id) { if (fill[id] == null) fill[id] = new Path(); return fill[id]; }
    private Path s(int id) { if (stroke[id] == null) stroke[id] = new Path(); return stroke[id]; }

    private void rr(Path p, float l, float t, float rt, float b, float rad) {
        r.set(l, t, rt, b);
        p.addRoundRect(r, rad, rad, Path.Direction.CW);
    }

    private void arc(Path p, float cx, float cy, float rad, float start, float sweep) {
        r.set(cx - rad, cy - rad, cx + rad, cy + rad);
        p.addArc(r, start, sweep);
    }

    private static void dpad(Path p, float cx, float cy, float size) {
        float a = size / 2, w = size * 0.18f;
        p.addRect(cx - a, cy - w, cx + a, cy + w, Path.Direction.CW);
        p.addRect(cx - w, cy - a, cx + w, cy + a, Path.Direction.CW);
    }

    /** Draw glyph centered at (cx, cy), size px square. Paint color/alpha set by caller; style is changed. */
    void draw(Canvas c, int id, float cx, float cy, float size, Paint paint) {
        c.save();
        c.translate(cx - size / 2, cy - size / 2);
        c.scale(size, size);
        if (fill[id] != null) {
            paint.setStyle(Paint.Style.FILL);
            c.drawPath(fill[id], paint);
        }
        if (stroke[id] != null) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(SW);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            c.drawPath(stroke[id], paint);
        }
        c.restore();
        paint.setStyle(Paint.Style.FILL);
    }
}
