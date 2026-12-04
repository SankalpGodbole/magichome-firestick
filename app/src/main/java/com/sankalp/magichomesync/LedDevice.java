package com.sankalp.magichomesync;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;

/** One Magic Home (Zengge) Wi-Fi controller, spoken to over its LAN protocol on TCP port 5577. */
public class LedDevice {
    static final int PORT = 5577;
    static final int PROTO_8 = 0, PROTO_9 = 1, PROTO_LEGACY = 2;

    final String ip;
    private Socket socket;
    private OutputStream out;
    private InputStream in;
    volatile boolean ok = false;
    volatile boolean connecting = false;
    volatile long nextRetry = 0;
    int model = -1;
    int proto = PROTO_8;
    private int[] last = null;

    LedDevice(String ip) {
        this.ip = ip;
    }

    static byte[] withChecksum(int... b) {
        byte[] out = new byte[b.length + 1];
        int sum = 0;
        for (int i = 0; i < b.length; i++) {
            out[i] = (byte) b[i];
            sum += b[i];
        }
        out[b.length] = (byte) (sum & 0xFF);
        return out;
    }

    static byte[] cmdPower(boolean on) {
        return withChecksum(0x71, on ? 0x23 : 0x24, 0x0F);
    }

    byte[] cmdColor(int r, int g, int b) {
        // 0x41 = set colour without saving to the controller's memory (fast, no flash wear)
        if (proto == PROTO_9) return withChecksum(0x41, r, g, b, 0, 0, 0xF0, 0x0F);
        if (proto == PROTO_LEGACY) return new byte[]{0x56, (byte) r, (byte) g, (byte) b, (byte) 0xAA};
        return withChecksum(0x41, r, g, b, 0, 0xF0, 0x0F);
    }

    /** Blocking connect; call from a background thread. */
    synchronized boolean connect() {
        closeQuietly();
        try {
            Socket s = new Socket();
            s.connect(new InetSocketAddress(ip, PORT), 2500);
            s.setTcpNoDelay(true);
            s.setSoTimeout(1500);
            socket = s;
            out = s.getOutputStream();
            in = s.getInputStream();
            model = queryModel();
            if (model == -1) proto = PROTO_LEGACY;
            else if (model == 0x25 || model == 0x35) proto = PROTO_9;
            else proto = PROTO_8;
            s.setSoTimeout(200);
            out.write(cmdPower(true));
            out.flush();
            last = null;
            ok = true;
            return true;
        } catch (IOException e) {
            closeQuietly();
            ok = false;
            return false;
        }
    }

    private int queryModel() {
        try {
            out.write(withChecksum(0x81, 0x8A, 0x8B));
            out.flush();
            byte[] buf = new byte[14];
            int got = 0;
            while (got < 14) {
                int n = in.read(buf, got, 14 - got);
                if (n <= 0) break;
                got += n;
            }
            if (got >= 2 && (buf[0] & 0xFF) == 0x81) return buf[1] & 0xFF;
        } catch (SocketTimeoutException e) {
            // old controllers don't answer the query
        } catch (IOException e) {
            // ignore
        }
        return -1;
    }

    /** Send a colour. Skips tiny changes unless force is set. Throws if the connection broke. */
    synchronized void setColor(int r, int g, int b, boolean force) throws IOException {
        if (!ok || out == null) throw new IOException("not connected");
        if (!force && last != null
                && Math.abs(r - last[0]) < 2 && Math.abs(g - last[1]) < 2 && Math.abs(b - last[2]) < 2) {
            return;
        }
        drain();
        out.write(cmdColor(r, g, b));
        out.flush();
        last = new int[]{r, g, b};
    }

    synchronized void powerOff() throws IOException {
        if (!ok || out == null) throw new IOException("not connected");
        out.write(cmdPower(false));
        out.flush();
    }

    private void drain() throws IOException {
        // Some firmwares reply to commands; read and discard so buffers never fill up.
        while (in != null && in.available() > 0) {
            byte[] junk = new byte[256];
            if (in.read(junk) < 0) throw new IOException("closed by controller");
        }
    }

    synchronized void close() {
        ok = false;
        closeQuietly();
    }

    private void closeQuietly() {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
        socket = null;
        out = null;
        in = null;
    }

    String modelText() {
        return model < 0 ? "unknown" : String.format("0x%02X", model);
    }
}
