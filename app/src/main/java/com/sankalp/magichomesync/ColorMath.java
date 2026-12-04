package com.sankalp.magichomesync;

import android.graphics.Color;

import java.nio.ByteBuffer;

/** Same colour logic as the PC app: favour vivid pixels, then make the result look good on LEDs. */
public class ColorMath {

    /** Result of sampling one frame: weighted colour (0..255 floats) and average luminance (0..1). */
    static class Sample {
        float r, g, b, lum;
    }

    /**
     * Sample an RGBA_8888 frame. edgesOnly ignores the middle of the screen (good for movies with
     * subtitles or when the strips sit behind the TV edges).
     */
    static Sample sample(ByteBuffer buf, int width, int height, int rowStride, int pixelStride,
                         boolean edgesOnly) {
        int bandX = Math.max(1, width / 6), bandY = Math.max(1, height / 5);
        int stepX = Math.max(1, width / 64), stepY = Math.max(1, height / 36);
        double tr = 0, tg = 0, tb = 0, tw = 0, lumSum = 0;
        int n = 0;
        int limit = buf.limit();
        for (int y = 0; y < height; y += stepY) {
            boolean innerY = y >= bandY && y < height - bandY;
            int rowBase = y * rowStride;
            for (int x = 0; x < width; x += stepX) {
                if (edgesOnly && innerY && x >= bandX && x < width - bandX) continue;
                int i = rowBase + x * pixelStride;
                if (i + 2 >= limit) break;
                int r = buf.get(i) & 0xFF, g = buf.get(i + 1) & 0xFF, b = buf.get(i + 2) & 0xFF;
                int mx = Math.max(r, Math.max(g, b));
                int mn = Math.min(r, Math.min(g, b));
                double sat = mx == 0 ? 0 : (mx - mn) / (double) mx;
                double val = mx / 255.0;
                double w = 0.05 + Math.pow(sat * val, 1.5) * 4.0;
                tr += r * w;
                tg += g * w;
                tb += b * w;
                tw += w;
                lumSum += (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0;
                n++;
            }
        }
        Sample s = new Sample();
        if (n == 0 || tw == 0) return s;
        s.r = (float) (tr / tw);
        s.g = (float) (tg / tw);
        s.b = (float) (tb / tw);
        s.lum = (float) (lumSum / n);
        return s;
    }

    /** Turn a sampled colour into a pleasant LED colour. Returns {r,g,b} 0..255. */
    static float[] grade(Sample s, int saturationPct, int brightnessPct, int minLightPct) {
        float[] hsv = new float[3];
        Color.RGBToHSV(clamp(s.r), clamp(s.g), clamp(s.b), hsv);
        float sat = Math.min(1f, hsv[1] * saturationPct / 100f);
        float v = hsv[2];
        // LEDs look washed out at low values - lift the value but keep dark scenes dark
        v = Math.min(1f, 0.25f * v + 0.75f * Math.min(1f, s.lum * 1.8f + v * 0.35f));
        v *= brightnessPct / 100f;
        v = Math.max(v, minLightPct / 100f);
        hsv[1] = sat;
        hsv[2] = v;
        int c = Color.HSVToColor(hsv);
        return new float[]{Color.red(c), Color.green(c), Color.blue(c)};
    }

    static int clamp(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }
}
