package com.sankalp.magichomesync;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Finds Magic Home controllers on the Wi-Fi by UDP broadcast on port 48899. Call off the main thread. */
public class Discovery {
    static final String PROBE = "HF-A11ASSISTHREAD";

    static List<String> find(Context ctx, int timeoutMs) {
        Map<String, String> found = new LinkedHashMap<>();
        WifiManager.MulticastLock lock = null;
        DatagramSocket sock = null;
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                lock = wm.createMulticastLock("magichome-discovery");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            sock = new DatagramSocket();
            sock.setBroadcast(true);
            sock.setSoTimeout(300);
            byte[] probe = PROBE.getBytes(StandardCharsets.US_ASCII);
            InetAddress bcast = InetAddress.getByName("255.255.255.255");
            long end = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[512];
            while (System.currentTimeMillis() < end) {
                try {
                    sock.send(new DatagramPacket(probe, probe.length, bcast, 48899));
                } catch (Exception ignored) {
                }
                long roundEnd = System.currentTimeMillis() + 600;
                while (System.currentTimeMillis() < roundEnd) {
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        sock.receive(p);
                        String text = new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII).trim();
                        if (text.equals(PROBE)) continue;
                        String[] parts = text.split(",");
                        if (parts.length >= 2 && parts[0].matches("\\d+\\.\\d+\\.\\d+\\.\\d+")) {
                            found.put(parts[0], parts.length > 2 ? parts[2] : "");
                        }
                    } catch (SocketTimeoutException e) {
                        // keep listening until the round ends
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (sock != null) sock.close();
            if (lock != null && lock.isHeld()) lock.release();
        }
        return new ArrayList<>(found.keySet());
    }
}
