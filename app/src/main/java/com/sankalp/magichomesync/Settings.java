package com.sankalp.magichomesync;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** User settings, shared between the screen (MainActivity) and the background sync (SyncService). */
public class Settings {
    static final String[] MODES = {"Screen - whole", "Screen - edges", "Music", "Static colour", "Off"};
    static final int SCREEN_WHOLE = 0, SCREEN_EDGES = 1, MUSIC = 2, STATIC = 3, OFF = 4;

    static volatile String ips = "";
    static volatile int mode = SCREEN_WHOLE;
    static volatile int brightness = 100;   // %
    static volatile int saturation = 140;   // % colour boost
    static volatile int smoothing = 55;     // 0 = instant, 95 = very slow
    static volatile int minLight = 3;       // % floor
    static volatile int fps = 20;           // updates per second sent to the strips
    static volatile int staticColor = 1;    // index into Music.COLORS

    // music
    static volatile int musicStyle = Music.SPECTRUM;
    static volatile int musicTheme = 0;
    static volatile int musicIntensity = 2;
    static volatile boolean dropStrobe = false;
    static volatile int sensitivity = 60;
    static volatile int customCount = 2;
    static final int[] custom = {11, 7, 2, 9};   // Pink, Cyan, Amber, Purple

    static boolean edgesOnly() {
        return mode == SCREEN_EDGES;
    }

    static boolean needsCapture() {
        return mode == SCREEN_WHOLE || mode == SCREEN_EDGES || mode == MUSIC;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static void load(Context c) {
        SharedPreferences p = prefs(c);
        ips = p.getString("ips", "");
        mode = clamp(p.getInt("mode", SCREEN_WHOLE), 0, MODES.length - 1);
        brightness = p.getInt("brightness", 100);
        saturation = p.getInt("saturation", 140);
        smoothing = p.getInt("smoothing", 55);
        minLight = p.getInt("minLight", 3);
        fps = p.getInt("fps", 20);
        staticColor = clamp(p.getInt("staticColor", 1), 0, Music.COLORS.length - 1);
        musicStyle = clamp(p.getInt("musicStyle", Music.SPECTRUM), 0, Music.STYLES.length - 1);
        musicTheme = clamp(p.getInt("musicTheme", 0), 0, Music.THEMES.length - 1);
        musicIntensity = clamp(p.getInt("musicIntensity", 2), 0, Music.INTENSITIES.length - 1);
        dropStrobe = p.getBoolean("dropStrobe", false);
        sensitivity = p.getInt("sensitivity", 60);
        customCount = clamp(p.getInt("customCount", 2), 1, 4);
        for (int i = 0; i < 4; i++) {
            custom[i] = clamp(p.getInt("custom" + i, custom[i]), 0, Music.COLORS.length - 1);
        }
    }

    static void save(Context c) {
        SharedPreferences.Editor e = prefs(c).edit()
                .putString("ips", ips)
                .putInt("mode", mode)
                .putInt("brightness", brightness)
                .putInt("saturation", saturation)
                .putInt("smoothing", smoothing)
                .putInt("minLight", minLight)
                .putInt("fps", fps)
                .putInt("staticColor", staticColor)
                .putInt("musicStyle", musicStyle)
                .putInt("musicTheme", musicTheme)
                .putInt("musicIntensity", musicIntensity)
                .putBoolean("dropStrobe", dropStrobe)
                .putInt("sensitivity", sensitivity)
                .putInt("customCount", customCount);
        for (int i = 0; i < 4; i++) e.putInt("custom" + i, custom[i]);
        e.apply();
    }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    static List<String> ipList() {
        List<String> out = new ArrayList<>();
        for (String part : ips.replace(';', ',').replace(' ', ',').split(",")) {
            String t = part.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }
}
