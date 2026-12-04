package com.sankalp.magichomesync;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Remote-friendly settings screen. Everything is a big focusable button so the D-pad works. */
public class MainActivity extends Activity {
    private static final int REQ_CAPTURE = 1;
    private static final int REQ_AUDIO = 3;

    private TextView statusView;
    private View swatch;
    private EditText ipEdit;
    private final List<Runnable> refreshers = new ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (SyncService.running || !directStatus) statusView.setText(SyncService.status);
            int c = SyncService.running ? SyncService.shownColor : directColor;
            swatch.setBackgroundColor(Color.rgb((c >> 16) & 255, (c >> 8) & 255, c & 255));
            ui.postDelayed(this, 500);
        }
    };
    private volatile boolean directStatus = false;   // status text set by a direct Static/Off action
    private volatile int directColor = 0;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Settings.load(this);
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        }
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(poll);
    }

    // ------------------------------------------------------------------ small UI helpers

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(17);
        b.setFocusable(true);
        b.setOnClickListener(l);
        return b;
    }

    private TextView label(String text, int sizeSp) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sizeSp);
        t.setTextColor(Color.WHITE);
        return t;
    }

    private TextView heading(String text) {
        TextView t = label(text, 21);
        t.setTextColor(Color.rgb(255, 200, 120));
        t.setPadding(0, dp(16), 0, dp(2));
        return t;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(3), 0, dp(3));
        return r;
    }

    private interface Getter { int get(); }
    private interface Setter { void set(int v); }
    private interface Text { String get(); }

    /** "Name: value  [-] [+]" row. */
    private View stepper(String name, String unit, int min, int max, int step, Getter get, Setter set) {
        LinearLayout r = row();
        TextView t = label("", 17);
        t.setMinWidth(dp(260));
        Runnable refresh = () -> t.setText(name + ": " + get.get() + unit);
        refresh.run();
        refreshers.add(refresh);
        r.addView(t);
        r.addView(button("  -  ", v -> {
            set.set(Math.max(min, get.get() - step));
            changed();
        }));
        r.addView(button("  +  ", v -> {
            set.set(Math.min(max, get.get() + step));
            changed();
        }));
        return r;
    }

    /** A button that cycles through options; its text always shows the current choice. */
    private Button cycler(Text text, Runnable next) {
        Button b = button(text.get(), null);
        b.setOnClickListener(v -> {
            next.run();
            changed();
        });
        refreshers.add(() -> b.setText(text.get()));
        return b;
    }

    /** Save, refresh all labels, and apply Static/Off right away if the sync isn't running. */
    private void changed() {
        Settings.save(this);
        for (Runnable r : refreshers) r.run();
        if (!SyncService.running && (Settings.mode == Settings.STATIC || Settings.mode == Settings.OFF)) {
            applyDirect();
        }
    }

    private static String colourName(int idx) {
        return Music.COLOR_NAMES[idx];
    }

    // ------------------------------------------------------------------ layout

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(18, 18, 24));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(48), dp(20), dp(48), dp(24));
        scroll.addView(col);

        LinearLayout head = row();
        head.addView(label("MagicHome Sync", 30));
        swatch = new View(this);
        GradientDrawable sw = new GradientDrawable();
        sw.setColor(Color.BLACK);
        swatch.setBackground(sw);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(48), dp(48));
        sp.leftMargin = dp(24);
        head.addView(swatch, sp);
        col.addView(head);

        statusView = label(SyncService.status, 16);
        statusView.setTextColor(Color.rgb(190, 200, 255));
        statusView.setPadding(0, dp(6), 0, dp(8));
        col.addView(statusView);

        // strips
        LinearLayout ipRow = row();
        ipRow.addView(label("Strips: ", 17));
        ipEdit = new EditText(this);
        ipEdit.setText(Settings.ips);
        ipEdit.setHint("e.g. 192.168.0.203, 192.168.0.208");
        ipEdit.setTextColor(Color.WHITE);
        ipEdit.setHintTextColor(Color.GRAY);
        ipEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ipEdit.setSingleLine(true);
        ipRow.addView(ipEdit, new LinearLayout.LayoutParams(dp(420), ViewGroup.LayoutParams.WRAP_CONTENT));
        ipRow.addView(button("Find strips", v -> findStrips()));
        col.addView(ipRow);

        // start / stop / mode
        LinearLayout runRow = row();
        Button start = button("Start", v -> startSync());
        runRow.addView(start);
        runRow.addView(button("Stop", v -> {
            stopService(new Intent(this, SyncService.class));
            SyncService.running = false;
            directStatus = false;
        }));
        runRow.addView(cycler(() -> "Mode: " + Settings.MODES[Settings.mode], () -> {
            Settings.mode = (Settings.mode + 1) % Settings.MODES.length;
            if (Settings.mode == Settings.MUSIC) askAudioPermission();
        }));
        col.addView(runRow);

        col.addView(stepper("Brightness", "%", 5, 100, 5, () -> Settings.brightness, v -> Settings.brightness = v));

        // screen
        col.addView(heading("Screen modes"));
        col.addView(stepper("Colour boost", "%", 50, 250, 10, () -> Settings.saturation, v -> Settings.saturation = v));
        col.addView(stepper("Smoothing", "", 0, 95, 5, () -> Settings.smoothing, v -> Settings.smoothing = v));
        col.addView(stepper("Min light", "%", 0, 30, 1, () -> Settings.minLight, v -> Settings.minLight = v));
        col.addView(stepper("Updates / sec", "", 5, 30, 5, () -> Settings.fps, v -> Settings.fps = v));

        // static
        col.addView(heading("Static colour"));
        LinearLayout stRow = row();
        stRow.addView(cycler(() -> "Colour: " + colourName(Settings.staticColor), () -> {
            Settings.staticColor = (Settings.staticColor + 1) % Music.COLORS.length;
            Settings.mode = Settings.STATIC;
        }));
        col.addView(stRow);

        // music
        col.addView(heading("Music mode"));
        TextView ver = label("This device: Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                + (AudioCapture.modern() ? " - full Music mode supported." : ""), 14);
        ver.setTextColor(Color.rgb(160, 160, 170));
        col.addView(ver);
        if (!AudioCapture.modern()) {
            TextView warn = label("This device is Android " + Build.VERSION.RELEASE + " (older Fire OS). Music mode "
                    + "uses a fallback way to hear the sound that works on many, but not all, devices.", 15);
            warn.setTextColor(Color.rgb(255, 150, 150));
            col.addView(warn);
        }
        LinearLayout m1 = row();
        m1.addView(cycler(() -> "Style: " + Music.STYLES[Settings.musicStyle],
                () -> Settings.musicStyle = (Settings.musicStyle + 1) % Music.STYLES.length));
        m1.addView(cycler(() -> "Theme: " + Music.THEMES[Settings.musicTheme],
                () -> Settings.musicTheme = (Settings.musicTheme + 1) % Music.THEMES.length));
        m1.addView(cycler(() -> "Intensity: " + Music.INTENSITIES[Settings.musicIntensity],
                () -> Settings.musicIntensity = (Settings.musicIntensity + 1) % Music.INTENSITIES.length));
        col.addView(m1);

        LinearLayout m2 = row();
        m2.addView(cycler(() -> "Drop strobe: " + (Settings.dropStrobe ? "on" : "off"),
                () -> Settings.dropStrobe = !Settings.dropStrobe));
        final int[] preset = {-1};
        m2.addView(cycler(() -> preset[0] < 0 ? "Preset: choose..." : "Preset: " + Music.PRESETS[preset[0]], () -> {
            preset[0] = (preset[0] + 1) % Music.PRESETS.length;
            int[] p = Music.PRESET_VALUES[preset[0]];
            Settings.musicStyle = p[0];
            Settings.musicTheme = p[1];
            Settings.musicIntensity = p[2];
            Settings.dropStrobe = p[3] == 1;
            if (Settings.mode != Settings.MUSIC) {
                Settings.mode = Settings.MUSIC;
                askAudioPermission();
            }
        }));
        col.addView(m2);
        col.addView(stepper("Beat sensitivity", "", 0, 100, 5, () -> Settings.sensitivity, v -> Settings.sensitivity = v));

        col.addView(stepper("My colours: use", "", 1, 4, 1, () -> Settings.customCount, v -> {
            Settings.customCount = v;
            Settings.musicTheme = Music.MY_COLOURS;
        }));
        LinearLayout mc = row();
        for (int i = 0; i < 4; i++) {
            final int slot = i;
            mc.addView(cycler(() -> (slot + 1) + ": " + (slot < Settings.customCount ? colourName(Settings.custom[slot]) : "off"),
                    () -> {
                        Settings.custom[slot] = (Settings.custom[slot] + 1) % Music.COLORS.length;
                        if (Settings.customCount < slot + 1) Settings.customCount = slot + 1;
                        Settings.musicTheme = Music.MY_COLOURS;
                    }));
        }
        col.addView(mc);

        TextView help = label("Start, then choose \"Start now\" on the screen-capture prompt, press Home and watch "
                + "anything. Everything changes live.\n"
                + "Pulse / Rolling switch colours on the beat. Spectrum: bass = first colour, highs = last.\n"
                + "If the lights stay dark in one app, that app blocks capture. In SmartTube, turn off tunneled playback.", 15);
        help.setTextColor(Color.rgb(160, 160, 170));
        help.setPadding(0, dp(14), 0, 0);
        col.addView(help);

        start.requestFocus();
        return scroll;
    }

    // ------------------------------------------------------------------ actions

    private void askAudioPermission() {
        if (Build.VERSION.SDK_INT >= 23 && !AudioCapture.hasPermission(this)) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
        }
    }

    private void findStrips() {
        statusView.setText("Searching your Wi-Fi for strips...");
        directStatus = true;
        Context app = getApplicationContext();
        new Thread(() -> {
            List<String> found = Discovery.find(app, 3000);
            ui.post(() -> {
                if (found.isEmpty()) {
                    statusView.setText("No strips found. Type their IPs (from the Magic Home app) and press Start.");
                } else {
                    String joined = TextUtils.join(", ", found);
                    ipEdit.setText(joined);
                    Settings.ips = joined;
                    Settings.save(this);
                    statusView.setText("Found " + found.size() + " strip(s): " + joined);
                }
            });
        }).start();
    }

    /** Static colour / Off without screen capture: just tell the strips once. */
    private void applyDirect() {
        Settings.ips = ipEdit.getText().toString().trim();
        Settings.save(this);
        List<String> ips = Settings.ipList();
        if (ips.isEmpty()) {
            statusView.setText("Press Find strips first (or type the strips' IPs).");
            directStatus = true;
            return;
        }
        final boolean off = Settings.mode == Settings.OFF;
        final int c = Music.COLORS[Settings.staticColor];
        final float k = Settings.brightness / 100f;
        final int r = Math.round(((c >> 16) & 255) * k), g = Math.round(((c >> 8) & 255) * k), b = Math.round((c & 255) * k);
        directStatus = true;
        statusView.setText(off ? "Turning strips off..." : "Setting " + colourName(Settings.staticColor) + "...");
        new Thread(() -> {
            int done = 0;
            for (String ip : ips) {
                LedDevice d = new LedDevice(ip);
                if (!d.connect()) continue;
                try {
                    if (off) d.powerOff();
                    else d.setColor(r, g, b, true);
                    done++;
                } catch (IOException ignored) {
                }
                d.close();
            }
            final int n = done;
            directColor = off ? 0 : (r << 16) | (g << 8) | b;
            ui.post(() -> statusView.setText((off ? "Strips off" : "Static colour: " + colourName(Settings.staticColor))
                    + " (" + n + " of " + ips.size() + " strips)"));
        }).start();
    }

    private void startSync() {
        Settings.ips = ipEdit.getText().toString().trim();
        Settings.save(this);
        if (Settings.ipList().isEmpty()) {
            statusView.setText("Press Find strips first (or type the strips' IPs).");
            directStatus = true;
            return;
        }
        if (!Settings.needsCapture()) {   // Static / Off: no screen capture needed
            applyDirect();
            return;
        }
        if (SyncService.running) {
            statusView.setText("Already running. Press Stop first to restart.");
            return;
        }
        if (Settings.mode == Settings.MUSIC) askAudioPermission();
        directStatus = false;
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAPTURE) return;
        if (resultCode != RESULT_OK || data == null) {
            statusView.setText("Screen capture was not allowed. Press Start and choose Start now.");
            directStatus = true;
            return;
        }
        Intent svc = new Intent(this, SyncService.class)
                .putExtra(SyncService.EXTRA_CODE, resultCode)
                .putExtra(SyncService.EXTRA_DATA, data);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
        else startService(svc);
        statusView.setText("Starting... you can press Home and watch anything now.");
    }
}
