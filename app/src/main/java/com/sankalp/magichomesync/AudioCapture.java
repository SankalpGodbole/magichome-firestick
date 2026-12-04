package com.sankalp.magichomesync;

import android.Manifest;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.audiofx.Visualizer;
import android.media.projection.MediaProjection;
import android.os.Build;

/**
 * Listens to the sound other apps are playing (no microphone) and feeds the beat detector.
 * Android 10+ (Fire OS 8): playback capture. Older (Fire OS 6/7): the system Visualizer on the
 * main output mix - the method music-visualizer apps use; it works on many but not all devices.
 */
public class AudioCapture {
    static final int RATE = 48000;
    static final int BLOCK = 1024;

    final Music.Detector detector = new Music.Detector();
    private AudioRecord record;
    private Thread thread;
    private volatile boolean running;
    private Visualizer visualizer;
    volatile String problem = null;
    volatile String method = "";

    /** True on Android 10+, where playback capture is available. */
    static boolean modern() {
        return Build.VERSION.SDK_INT >= 29;
    }

    /** Some way to hear the sound exists on every supported version (the old one may still fail). */
    static boolean supported() {
        return true;
    }

    static boolean hasPermission(Context c) {
        return Build.VERSION.SDK_INT < 23
                || c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    boolean start(Context ctx, MediaProjection projection) {
        if (!hasPermission(ctx)) {
            problem = "Allow the audio permission (open the app and pick Music mode again).";
            return false;
        }
        if (!modern()) return startVisualizer();
        try {
            record = build(projection);
            record.startRecording();
        } catch (Exception e) {
            problem = "Couldn't capture sound: " + e.getMessage();
            record = null;
            return false;
        }
        method = "playback capture";
        running = true;
        thread = new Thread(this::loop, "audio");
        thread.start();
        problem = null;
        return true;
    }

    @TargetApi(29)
    private AudioRecord build(MediaProjection projection) {
        AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build();
        AudioFormat fmt = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        return new AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(Math.max(min, BLOCK * 2 * 4))
                .setAudioPlaybackCaptureConfig(cfg)
                .build();
    }

    private void loop() {
        short[] buf = new short[BLOCK];
        float[] x = new float[BLOCK];
        while (running) {
            int got = 0;
            while (got < BLOCK && running) {
                int n = record.read(buf, got, BLOCK - got);
                if (n <= 0) {
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        return;
                    }
                    continue;
                }
                got += n;
            }
            if (!running) break;
            for (int i = 0; i < BLOCK; i++) x[i] = buf[i] / 32768f;
            double[] f = Music.features(x, RATE);
            detector.update(f[0], f[1], f[2], f[3], f[4], System.nanoTime() / 1e9);
        }
    }

    /** Older Android: listen to the whole output mix (audio session 0). */
    private boolean startVisualizer() {
        try {
            visualizer = new Visualizer(0);
            int[] range = Visualizer.getCaptureSizeRange();
            visualizer.setCaptureSize(Math.min(range[1], BLOCK));
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer v, byte[] wave, int samplingRateMilliHz) {
                    int n = Integer.highestOneBit(Math.max(2, wave.length));
                    float[] x = new float[n];
                    for (int i = 0; i < n; i++) x[i] = ((wave[i] & 0xFF) - 128) / 128f;
                    int rate = samplingRateMilliHz > 0 ? samplingRateMilliHz / 1000 : 44100;
                    double[] f = Music.features(x, rate);
                    detector.update(f[0], f[1], f[2], f[3], f[4], System.nanoTime() / 1e9);
                }

                @Override
                public void onFftDataCapture(Visualizer v, byte[] fft, int samplingRate) {
                }
            }, Visualizer.getMaxCaptureRate(), true, false);
            visualizer.setEnabled(true);
        } catch (Throwable e) {
            if (visualizer != null) {
                try {
                    visualizer.release();
                } catch (Throwable ignored) {
                }
                visualizer = null;
            }
            problem = "This Fire Stick doesn't let apps hear its sound (" + e.getClass().getSimpleName()
                    + "). Use the PC app for music.";
            return false;
        }
        problem = null;
        method = "visualizer (older Fire OS)";
        return true;
    }

    void stop() {
        if (visualizer != null) {
            try {
                visualizer.setEnabled(false);
                visualizer.release();
            } catch (Throwable ignored) {
            }
            visualizer = null;
        }
        running = false;
        if (record != null) {
            try {
                record.stop();
            } catch (Exception ignored) {
            }
            record.release();
            record = null;
        }
    }
}
