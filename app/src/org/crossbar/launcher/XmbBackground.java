package org.crossbar.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;

/** Theme colors + the XMB wave background, rendered once into a cached RGB_565 bitmap. */
final class XmbBackground {
    static final String[] NAMES = {"Ocean", "Crimson", "Emerald", "Violet", "Amber", "Teal", "Rose", "Graphite"};
    // gradient top / bottom per theme
    private static final int[] TOP = {0xff2456a6, 0xff98243a, 0xff1b7a4f, 0xff5b33a0, 0xffa8661a, 0xff167a86, 0xff9a3474, 0xff50565f};
    private static final int[] BOT = {0xff050d26, 0xff1c0409, 0xff03160d, 0xff0e0623, 0xff1f1003, 0xff021518, 0xff1c0514, 0xff0a0b0d};

    static int count() { return NAMES.length; }
    static int norm(int t) { return ((t % NAMES.length) + NAMES.length) % NAMES.length; }
    /** Light accent of a theme (for highlights and swatches). */
    static int accent(int t) { return blend(TOP[norm(t)], 0xffffffff, 0.35f); }

    static Bitmap render(Bitmap reuse, int w, int h, int theme) {
        theme = norm(theme);
        Bitmap b = reuse != null && reuse.getWidth() == w && reuse.getHeight() == h
                ? reuse : Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        p.setShader(new LinearGradient(0, 0, w * 0.3f, h, TOP[theme], BOT[theme], Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        // soft light from the upper left
        p.setShader(new RadialGradient(w * 0.22f, -h * 0.1f, w * 0.75f, 0x33ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        // darken the bottom a little so list text keeps contrast
        p.setShader(new LinearGradient(0, h * 0.55f, 0, h, 0x00000000, 0x55000000, Shader.TileMode.CLAMP));
        c.drawRect(0, h * 0.55f, w, h, p);

        // wave ribbons: {base y, amplitude, wavelength, phase, thickness, thickness var, alpha}
        float[][] waves = {
                {0.60f, 0.07f, 1.35f, 0.3f, 0.09f, 0.06f, 0x22},
                {0.66f, 0.08f, 0.95f, 2.4f, 0.035f, 0.03f, 0x30},
                {0.56f, 0.05f, 1.8f, 4.1f, 0.14f, 0.08f, 0x14},
        };
        Path path = new Path(), edge = new Path();
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1.5f);
        int steps = w / 6;
        for (float[] wv : waves) {
            path.reset(); edge.reset();
            float k = (float) (2 * Math.PI / (wv[2] * w));
            float minY = h;
            for (int i = 0; i <= steps; i++) {
                float x = i * w / (float) steps;
                float y = h * (wv[0] + wv[1] * (float) Math.sin(x * k + wv[3]));
                if (i == 0) { path.moveTo(x, y); edge.moveTo(x, y); } else { path.lineTo(x, y); edge.lineTo(x, y); }
                minY = Math.min(minY, y);
            }
            for (int i = steps; i >= 0; i--) {
                float x = i * w / (float) steps;
                float y = h * (wv[0] + wv[1] * (float) Math.sin(x * k + wv[3])
                        + wv[4] + wv[5] * (float) Math.sin(x * k * 0.7f + wv[3] * 1.7f));
                path.lineTo(x, y);
            }
            path.close();
            int a = (int) wv[6];
            p.setShader(new LinearGradient(0, minY, 0, minY + h * (wv[1] * 2 + wv[4] + wv[5]),
                    (a << 24) | 0xffffff, ((a / 4) << 24) | 0xffffff, Shader.TileMode.CLAMP));
            c.drawPath(path, p);
            line.setColor(((Math.min(255, a * 2)) << 24) | 0xffffff);
            c.drawPath(edge, line);
        }
        return b;
    }

    static int blend(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xff000000 | (r << 16) | (g << 8) | bl;
    }
}
