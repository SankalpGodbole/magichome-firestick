package com.sankalp.magichomesync;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Music mode, ported from the PC app: beat detection on the sound the device is playing, plus
 * styles (Pulse, Classic, Spectrum, Rolling, Volume meter), colour themes, intensity levels,
 * presets and a drop strobe. Pure Java (no Android classes) so it can be unit-tested anywhere.
 */
public class Music {

    // ---------------------------------------------------------------- colours you can pick on a TV
    static final String[] COLOR_NAMES = {"Red", "Orange", "Amber", "Yellow", "Lime", "Green", "Teal",
            "Cyan", "Blue", "Purple", "Magenta", "Pink", "Warm white", "Cool white"};
    static final int[] COLORS = {0xFF0000, 0xFF6A00, 0xFFB000, 0xFFE000, 0x80FF00, 0x00FF40, 0x00FFB0,
            0x00D0FF, 0x0040FF, 0x8000FF, 0xFF00C0, 0xFF3080, 0xFFB070, 0xD0E0FF};

    // ---------------------------------------------------------------- options
    static final String[] STYLES = {"Pulse", "Classic", "Spectrum", "Rolling", "Volume meter"};
    static final int PULSE = 0, CLASSIC = 1, SPECTRUM = 2, ROLLING = 3, VOLUME = 4;

    static final String[] THEMES = {"Party", "Neon", "Sunset", "Fire", "Ocean", "Pastel", "Warm red", "My colours"};
    static final int MY_COLOURS = 7;
    static final int[][] THEME_COLORS = {
            {0xFF0000, 0xFF8000, 0xFFE600, 0x00FF3C, 0x00DCFF, 0x003CFF, 0xA000FF, 0xFF00AA},
            {0xFF008C, 0x00E6FF, 0x9600FF, 0x00FF96},
            {0xFF5A00, 0xFF283C, 0xDC0078, 0x7800C8},
            {0xFF0000, 0xFF3200, 0xFF7800, 0xFFBE14},
            {0x0028FF, 0x0096FF, 0x00FFC8, 0x96DCFF},
            {0xFF96AA, 0xFFC88C, 0xFFFA96, 0x96FFBE, 0x96C8FF, 0xD2A0FF},
            {0xFF1905, 0xFF370F},
            null};

    static final String[] INTENSITIES = {"Subtle", "Moderate", "High", "Extreme"};
    // amp: beat flash strength, decay: fade per 1/15 s, base: light between beats,
    // every: change colour every N beats, sens: sensitivity bonus
    static final double[][] INTENSITY = {
            {0.47, 0.88, 0.40, 4, -15},
            {0.58, 0.80, 0.28, 2, 0},
            {0.78, 0.72, 0.16, 1, 10},
            {0.85, 0.58, 0.05, 1, 20}};

    static final String[] PRESETS = {"House party", "EDM / bass", "Lo-fi / chill", "Romantic", "Gaming playlist"};
    // style, theme, intensity, strobe(0/1)
    static final int[][] PRESET_VALUES = {
            {ROLLING, 0, 2, 0},
            {PULSE, 1, 3, 1},
            {CLASSIC, 2, 0, 0},
            {VOLUME, 6, 0, 0},
            {SPECTRUM, 1, 1, 0}};

    static final double GAMMA = 2.0;   // contrast between beats and gaps
    static final int MIN_FPS = 28;     // music needs fast updates to feel crisp

    // ================================================================ beat detector
    static class Detector {
        private final ArrayList<Double> hist = new ArrayList<>();
        private final ArrayList<Double> kicks = new ArrayList<>();
        private double lastBeat = 0, peak = 1e-6, level = 0, lastUpdate = 0;
        private boolean beatPending = false, dropPending = false;
        private double[] bandAvg = null;
        final double[] bands = new double[3];
        volatile int sensitivity = 60;

        /** bass = energy 30-150 Hz, rms = loudness, low/mid/high = band energies. now in seconds. */
        synchronized void update(double bass, double rms, double low, double mid, double high, double now) {
            double[] v = {low, mid, high};
            if (bandAvg == null) bandAvg = new double[]{low + 1e-9, mid + 1e-9, high + 1e-9};
            for (int i = 0; i < 3; i++) {
                bandAvg[i] = bandAvg[i] * 0.985 + v[i] * 0.015;
                double ratio = rms > 1e-4 ? Math.min(3.0, v[i] / (bandAvg[i] + 1e-12)) : 0.0;
                bands[i] = bands[i] * 0.5 + ratio * 0.5;
            }
            peak = Math.max(rms, peak * 0.9995);
            double target = peak > 1e-4 ? Math.min(1.0, rms / (peak + 1e-9)) : 0.0;
            level = level * 0.6 + target * 0.4;
            hist.add(bass);
            if (hist.size() > 70) hist.remove(0);
            if (hist.size() >= 10 && peak > 1e-4) {
                int n = hist.size() - 1;
                double mean = 0;
                for (int i = 0; i < n; i++) mean += hist.get(i);
                mean /= n;
                double var = 0;
                for (int i = 0; i < n; i++) var += (hist.get(i) - mean) * (hist.get(i) - mean);
                double std = Math.sqrt(var / n);
                double k = 2.2 - 1.6 * (sensitivity / 100.0);   // higher sensitivity -> lower threshold
                if (bass > mean + k * std && bass > mean * 1.3 && now - lastBeat > 0.13) {
                    // Drop = this kick is far stronger than recent kicks, or a loud kick returns after 2+ s
                    if (!kicks.isEmpty()) {
                        double[] sorted = new double[kicks.size()];
                        for (int i = 0; i < sorted.length; i++) sorted[i] = kicks.get(i);
                        Arrays.sort(sorted);
                        double ref = sorted[sorted.length / 2];
                        if ((kicks.size() >= 4 && bass > ref * 2.5)
                                || (now - lastBeat > 2.0 && level > 0.45 && bass > ref * 0.8)) {
                            dropPending = true;
                            kicks.clear();
                            for (int i = 0; i < 4; i++) kicks.add(bass);   // new normal: fire once per drop
                        }
                    }
                    kicks.add(bass);
                    while (kicks.size() > 8) kicks.remove(0);
                    lastBeat = now;
                    beatPending = true;
                }
            }
            lastUpdate = now;
        }

        /** {beat (1/0), loudness 0..1}. */
        synchronized double[] take(double now) {
            double beat = beatPending ? 1 : 0;
            beatPending = false;
            return new double[]{beat, now - lastUpdate < 0.4 ? level : 0.0};
        }

        /** Current loudness 0..1 without consuming the beat flag (for status display). */
        synchronized double peekLevel(double now) {
            return now - lastUpdate < 0.4 ? level : 0.0;
        }

        synchronized boolean takeDrop() {
            boolean d = dropPending;
            dropPending = false;
            return d;
        }

        synchronized double[] bandLevels() {
            return bands.clone();
        }
    }

    // ================================================================ audio features
    /** {bass, rms, low, mid, high} for a block of mono samples in -1..1. Length must be a power of two. */
    static double[] features(float[] x, int sampleRate) {
        int n = x.length;
        double[] re = new double[n], im = new double[n];
        double sumSq = 0;
        for (int i = 0; i < n; i++) {
            double w = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1));   // Hann window
            re[i] = x[i] * w;
            sumSq += x[i] * x[i];
        }
        fft(re, im);
        double bass = 0, low = 0, mid = 0, high = 0;
        for (int k = 0; k <= n / 2; k++) {
            double f = k * (double) sampleRate / n;
            double p = re[k] * re[k] + im[k] * im[k];
            if (f >= 30 && f <= 150) bass += p;
            if (f >= 20 && f < 250) low += p;
            else if (f >= 250 && f < 2500) mid += p;
            else if (f >= 2500 && f < 14000) high += p;
        }
        return new double[]{bass, Math.sqrt(sumSq / n), low, mid, high};
    }

    /** In-place iterative radix-2 FFT. */
    static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int j = 0; j < len / 2; j++) {
                    int a = i + j, b = i + j + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi;
                    re[a] += xr; im[a] += xi;
                    double ncr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = ncr;
                }
            }
        }
    }

    // ================================================================ lighting engine
    static class Engine {
        double pos = 0, pulse = 0, lastStrobe = -10, strobeUntil = 0, lastT = -1;
        int beatCount = 0, rollIndex = 0;
        double[] rollPrev = null;

        static double[] rgb(int c) {
            return new double[]{(c >> 16) & 255, (c >> 8) & 255, c & 255};
        }

        static List<double[]> palette(int theme, int[] custom, int customCount) {
            List<double[]> pal = new ArrayList<>();
            if (theme == MY_COLOURS) {
                for (int i = 0; i < Math.max(1, Math.min(4, customCount)); i++) pal.add(rgb(COLORS[custom[i]]));
            } else {
                for (int c : THEME_COLORS[theme]) pal.add(rgb(c));
            }
            return pal;
        }

        static double[] blend(List<double[]> pal, double pos) {
            int n = pal.size();
            if (n == 1) return pal.get(0);
            pos = ((pos % n) + n) % n;
            int i = (int) pos;
            double f = pos - i;
            double[] a = pal.get(i), b = pal.get((i + 1) % n);
            return new double[]{a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f};
        }

        static int shade(double[] c, double bright) {
            double m = Math.max(c[0], Math.max(c[1], c[2]));
            if (m <= 0) m = 1;
            double k = 255.0 * Math.max(0, Math.min(1, bright)) / m;
            return (clamp(c[0] * k) << 16) | (clamp(c[1] * k) << 8) | clamp(c[2] * k);
        }

        static int clamp(double v) {
            return (int) Math.max(0, Math.min(255, Math.round(v)));
        }

        /**
         * One frame of music lighting. Returns one packed 0xRRGGBB colour per strip.
         * now in seconds.
         */
        int[] frame(Detector det, double now, int strips, int style, int theme, int intensity, boolean strobe,
                    int sensitivity, int brightnessPct, int minLightPct, int[] custom, int customCount) {
            double[] it = INTENSITY[Math.max(0, Math.min(3, intensity))];
            double amp = it[0], decay = it[1], base = it[2];
            int every = (int) it[3];
            det.sensitivity = (int) Math.max(0, Math.min(100, sensitivity + it[4]));
            double[] tk = det.take(now);
            boolean beat = tk[0] > 0;
            double level = tk[1];
            double[] bands = det.bandLevels();
            double dt = lastT < 0 ? 0 : Math.min(0.5, now - lastT);
            lastT = now;
            List<double[]> pal = palette(theme, custom, customCount);
            int n = pal.size();

            pulse = beat ? 1.0 : pulse * Math.pow(decay, dt * 15);
            if (beat) beatCount++;
            boolean change = beat && beatCount % every == 0;

            double[] color;
            double bright;
            if (style == SPECTRUM) {
                double[] w = new double[3];
                double sum = 0;
                for (int i = 0; i < 3; i++) {
                    w[i] = Math.pow(Math.max(0, bands[i] - 0.7), 3);
                    sum += w[i];
                }
                if (sum > 1e-6) {
                    double target = (w[1] * 0.5 + w[2] * 1.0) / sum * (n > 1 ? n - 1 : 0);
                    pos += (target - pos) * 0.45;
                }
                color = n > 1 ? blend(pal, pos) : pal.get(0);
                bright = base + 0.5 * level + amp * pulse * 0.85;
            } else if (style == CLASSIC) {
                pos += dt * (0.08 + 0.5 * level) * (1 + 1.0 / every);
                if (change) pos += 0.25;
                color = blend(pal, pos);
                bright = 0.25 + base * 0.5 + 0.45 * level + amp * 0.6 * pulse;
            } else if (style == VOLUME) {
                pos += dt * 0.05;
                color = blend(pal, pos);
                bright = 0.08 + 0.92 * Math.pow(level, 0.8) * (0.75 + 0.25 * amp / 0.85) + 0.15 * amp * pulse;
            } else {   // Pulse and Rolling: next colour on the beat, flash, fade
                if (change) {
                    rollPrev = blend(pal, pos);
                    pos = n > 1 ? (Math.round(pos) + 1) % n : 0;
                    rollIndex++;
                }
                color = pal.get((int) (Math.round(pos) % n));
                bright = base + 0.25 * level + amp * pulse;
            }

            bright = Math.pow(Math.max(0, Math.min(1, bright)), GAMMA) * brightnessPct / 100.0;
            double floor = minLightPct / 100.0;
            bright = level > 0.02 ? Math.max(bright, floor) : floor;

            int[] out = new int[Math.max(1, strips)];
            if (det.takeDrop() && strobe && now - lastStrobe > 1.2) {
                strobeUntil = now + 0.09;
                lastStrobe = now;
            }
            if (now < strobeUntil) {
                int w = clamp(255.0 * brightnessPct / 100.0);
                Arrays.fill(out, (w << 16) | (w << 8) | w);
                return out;
            }
            int main = shade(color, bright);
            if (style == ROLLING && strips > 1) {
                int dim = shade(rollPrev != null ? rollPrev : color, Math.max(floor, bright * 0.18));
                int active = rollIndex % strips;
                for (int i = 0; i < strips; i++) out[i] = i == active ? main : dim;
            } else {
                Arrays.fill(out, main);
            }
            return out;
        }
    }
}
