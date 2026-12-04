package com.sankalp.magichomesync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Captures the screen (small, scaled-down copy), works out the colour and streams it to every
 * Magic Home controller. Runs as a foreground service so it keeps going while you watch other apps.
 */
public class SyncService extends Service {
    static final String EXTRA_CODE = "code";
    static final String EXTRA_DATA = "data";
    private static final String CHANNEL = "sync";

    static volatile String status = "Stopped";
    static volatile boolean running = false;
    static volatile int shownColor = 0;

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader reader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private Thread sender;
    private PowerManager.WakeLock wakeLock;
    private final List<LedDevice> devices = new ArrayList<>();
    private AudioCapture audio;
    private long lastAudioTry = 0;
    private final Music.Engine musicEngine = new Music.Engine();

    private volatile ColorMath.Sample latest;
    private volatile long lastFrameAt = 0;
    private volatile int frames = 0;
    private long lastProcessed = 0;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || running) {
            return START_NOT_STICKY;
        }
        startForegroundCompat();
        Settings.load(this);

        int code = intent.getIntExtra(EXTRA_CODE, 0);
        Intent data = intent.getParcelableExtra(EXTRA_DATA);
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        try {
            projection = mpm.getMediaProjection(code, data);
        } catch (Exception e) {
            projection = null;
        }
        if (projection == null) {
            status = "Screen capture was not allowed. Press Start and choose Allow / Start now.";
            stopSelf();
            return START_NOT_STICKY;
        }

        captureThread = new HandlerThread("capture");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                stopSelf();
            }
        }, captureHandler);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MagicHomeSync:sync");
            wakeLock.acquire();
        }

        running = true;
        startCapture();
        sender = new Thread(this::senderLoop, "sender");
        sender.start();
        return START_NOT_STICKY;
    }

    private void startForegroundCompat() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "LED sync", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), piFlags);
        Notification n = b.setContentTitle("MagicHome Sync")
                .setContentText("Your LED strips are following the screen")
                .setSmallIcon(R.drawable.ic_notify)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, n);
        }
    }

    private void startCapture() {
        WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics real = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(real);
        int w = 128;
        int h = Math.max(2, Math.round(128f * real.heightPixels / Math.max(1, real.widthPixels)));
        if (h % 2 == 1) h++;
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(r -> {
            Image img = null;
            try {
                img = r.acquireLatestImage();
                if (img == null) return;
                long now = System.currentTimeMillis();
                if (now - lastProcessed < 25) return;   // ~40 per second is plenty
                lastProcessed = now;
                Image.Plane p = img.getPlanes()[0];
                latest = ColorMath.sample(p.getBuffer(), img.getWidth(), img.getHeight(),
                        p.getRowStride(), p.getPixelStride(), Settings.edgesOnly());
                lastFrameAt = now;
                frames++;
            } catch (Exception ignored) {
            } finally {
                if (img != null) img.close();
            }
        }, captureHandler);
        virtualDisplay = projection.createVirtualDisplay("MagicHomeSync", w, h, real.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, captureHandler);
    }

    private void reconnectLater(LedDevice d) {
        if (d.connecting) return;
        d.connecting = true;
        new Thread(() -> {
            d.connect();
            if (!d.ok) d.nextRetry = System.currentTimeMillis() + 3000;
            d.connecting = false;
        }, "connect-" + d.ip).start();
    }

    /** Colour for each strip this frame, as packed 0xRRGGBB. */
    private int[] musicFrame() {
        long nowMs = System.currentTimeMillis();
        boolean retry = audio != null && audio.problem != null && AudioCapture.supported() && nowMs - lastAudioTry > 3000;
        if (audio == null || retry) {
            // (re)try: e.g. the audio permission may have just been granted
            if (audio != null) audio.stop();
            lastAudioTry = nowMs;
            audio = new AudioCapture();
            audio.start(this, projection);   // on failure, audio.problem explains why (shown in status)
        }
        if (audio == null || audio.problem != null) {
            int m = ColorMath.clamp(255f * Settings.minLight / 100f);
            int[] out = new int[Math.max(1, devices.size())];
            java.util.Arrays.fill(out, (m << 16) | (m << 8) | m);
            return out;
        }
        return musicEngine.frame(audio.detector, System.nanoTime() / 1e9, devices.size(),
                Settings.musicStyle, Settings.musicTheme, Settings.musicIntensity, Settings.dropStrobe,
                Settings.sensitivity, Settings.brightness, Settings.minLight, Settings.custom, Settings.customCount);
    }

    private void senderLoop() {
        for (String ip : Settings.ipList()) devices.add(new LedDevice(ip));
        for (LedDevice d : devices) d.connect();

        float[] cur = null;
        long lastForce = 0, lastStatus = 0, blackSince = 0;
        int framesAtLastStatus = 0;
        while (running) {
            long t0 = System.currentTimeMillis();
            int mode = Settings.mode;
            ColorMath.Sample s = latest;
            int[] perStrip;
            if (mode == Settings.MUSIC) {
                perStrip = musicFrame();
                cur = null;
            } else {
                float[] target;
                if (mode == Settings.OFF) {
                    target = new float[]{0, 0, 0};
                } else if (mode == Settings.STATIC) {
                    int c = Music.COLORS[Settings.staticColor];
                    float k = Settings.brightness / 100f;
                    target = new float[]{((c >> 16) & 255) * k, ((c >> 8) & 255) * k, (c & 255) * k};
                } else if (s == null) {
                    float m = 255f * Settings.minLight / 100f;
                    target = new float[]{m, m, m};
                } else {
                    target = ColorMath.grade(s, Settings.saturation, Settings.brightness, Settings.minLight);
                }
                float k = Math.max(0f, Math.min(0.95f, Settings.smoothing / 100f));
                if (cur == null) cur = target.clone();
                else for (int i = 0; i < 3; i++) cur[i] = cur[i] * k + target[i] * (1 - k);
                int packed = (ColorMath.clamp(cur[0]) << 16) | (ColorMath.clamp(cur[1]) << 8) | ColorMath.clamp(cur[2]);
                perStrip = new int[]{packed};
            }

            // Re-send every 0.5 s even if unchanged, so nothing else (e.g. a phone app) takes over.
            boolean force = t0 - lastForce > 500;
            if (force) lastForce = t0;
            int okCount = 0;
            for (int i = 0; i < devices.size(); i++) {
                LedDevice d = devices.get(i);
                int c = perStrip[Math.min(i, perStrip.length - 1)];
                if (d.ok) {
                    try {
                        d.setColor((c >> 16) & 255, (c >> 8) & 255, c & 255, force);
                        okCount++;
                    } catch (IOException e) {
                        d.close();
                        d.nextRetry = t0 + 2000;
                    }
                } else if (!d.connecting && t0 >= d.nextRetry) {
                    reconnectLater(d);
                }
            }
            int shown = perStrip[0];
            for (int c : perStrip) {
                if (((c >> 16) & 255) + ((c >> 8) & 255) + (c & 255) > ((shown >> 16) & 255) + ((shown >> 8) & 255) + (shown & 255)) shown = c;
            }
            shownColor = shown;

            if (t0 - lastStatus >= 1000) {
                int fps = frames - framesAtLastStatus;
                framesAtLastStatus = frames;
                lastStatus = t0;
                boolean black = s != null && s.lum < 0.01f && Math.max(s.r, Math.max(s.g, s.b)) < 4;
                if (black) {
                    if (blackSince == 0) blackSince = t0;
                } else {
                    blackSince = 0;
                }
                StringBuilder st = new StringBuilder();
                st.append("Running (").append(Settings.MODES[mode]).append(") - ").append(okCount).append(" of ")
                        .append(devices.size()).append(" strips connected");
                st.append(String.format(" - colour #%06X", shown));
                if (mode == Settings.MUSIC) {
                    if (audio != null && audio.problem != null) st.append("\n").append(audio.problem);
                    else {
                        double lvl = audio != null ? audio.detector.peekLevel(System.nanoTime() / 1e9) : 0;
                        st.append("\nListening via ").append(audio != null ? audio.method : "?")
                                .append(lvl > 0.01 ? " - hearing sound." : " - no sound heard yet; play some music.");
                    }
                } else if (mode == Settings.SCREEN_WHOLE || mode == Settings.SCREEN_EDGES) {
                    if (s == null) st.append("\nWaiting for the first picture...");
                    else if (blackSince != 0 && t0 - blackSince > 3000)
                        st.append("\nScreen looks black - this app may block screen capture.");
                    else st.append("\nCapturing ").append(fps).append(" pictures/sec (0 is normal on a still screen).");
                }
                for (LedDevice d : devices) {
                    if (!d.ok) st.append("\nCan't reach ").append(d.ip).append(" - retrying...");
                }
                status = st.toString();
            }

            int rate = Math.max(5, Math.min(30, Settings.fps));
            if (mode == Settings.MUSIC) rate = Math.max(rate, Music.MIN_FPS);
            long wait = 1000L / rate - (System.currentTimeMillis() - t0);
            if (wait > 0) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
        // Turn the strips dark when stopping - unless the user switched to Static/Off,
        // in which case the app sets that colour itself.
        boolean leaveAlone = Settings.mode == Settings.STATIC || Settings.mode == Settings.OFF;
        for (LedDevice d : devices) {
            try {
                if (d.ok && !leaveAlone) d.setColor(0, 0, 0, true);
            } catch (IOException ignored) {
            }
            d.close();
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (sender != null) {
            try {
                sender.join(1500);
            } catch (InterruptedException ignored) {
            }
        }
        if (audio != null) audio.stop();
        if (virtualDisplay != null) virtualDisplay.release();
        if (reader != null) reader.close();
        if (projection != null) {
            try {
                projection.stop();
            } catch (Exception ignored) {
            }
        }
        if (captureThread != null) captureThread.quitSafely();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (!status.startsWith("Screen capture was not allowed")) status = "Stopped";
        super.onDestroy();
    }
}
