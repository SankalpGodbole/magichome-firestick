package com.sankalp.magichomesync;

import android.Manifest;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.Build;

/**
 * Listens to the sound other apps are playing (no microphone) using Android 10+'s playback capture,
 * and feeds the beat detector. Older Android versions can't do this.
 */
public class AudioCapture {
    static final int RATE = 48000;
    static final int BLOCK = 1024;

    final Music.Detector detector = new Music.Detector();
    private AudioRecord record;
    private Thread thread;
    private volatile boolean running;
    volatile String problem = null;

    static boolean supported() {
        return Build.VERSION.SDK_INT >= 29;
    }

    static boolean hasPermission(Context c) {
        return Build.VERSION.SDK_INT < 23
                || c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    boolean start(Context ctx, MediaProjection projection) {
        if (!supported()) {
            problem = "Music mode needs Android 10 or newer (Fire OS 8).";
            return false;
        }
        if (!hasPermission(ctx)) {
            problem = "Allow the audio permission (open the app and pick Music mode again).";
            return false;
        }
        try {
            record = build(projection);
            record.startRecording();
        } catch (Exception e) {
            problem = "Couldn't capture sound: " + e.getMessage();
            record = null;
            return false;
        }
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

    void stop() {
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
