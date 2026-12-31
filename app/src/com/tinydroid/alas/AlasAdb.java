package com.tinydroid.alas;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.BindException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** A very small adb client: just enough to run `adb shell` commands against a local, no-auth adbd. */
final class AlasAdb implements AutoCloseable {
    static final int DEFAULT_PORT = 5566;
    static volatile int port = DEFAULT_PORT;

    // Bind on loopback only. Do not send a probe or commands to a busy port.
    static int availablePort(int preferred) throws IOException {
        for (int candidate : new int[]{preferred, DEFAULT_PORT, 0}) {
            try (ServerSocket reserve = new ServerSocket()) {
                reserve.setReuseAddress(false);
                reserve.bind(new InetSocketAddress("127.0.0.1", candidate));
                return reserve.getLocalPort();
            } catch (BindException e) {
                if (candidate == 0) throw e;
            }
        }
        throw new IOException("无法分配本机 ADB 端口");
    }

    static String serial() { return "127.0.0.1:" + port; }

    static boolean managedSerial(String serial, String last) {
        return serial.equals("127.0.0.1:" + DEFAULT_PORT) || (!last.isEmpty() && serial.equals(last));
    }

    private static final int A_CNXN = 0x4e584e43, A_AUTH = 0x48545541, A_OPEN = 0x4e45504f,
            A_OKAY = 0x59414b4f, A_CLSE = 0x45534c43, A_WRTE = 0x45545257;
    private static final int DEFAULT_TIMEOUT = 15000;

    private final Socket sock;
    private final InputStream in;
    private final OutputStream out;
    private int nextId = 1;
    private String banner;

    private AlasAdb(Socket s) throws IOException {
        sock = s;
        in = s.getInputStream();
        out = s.getOutputStream();
    }

    static AlasAdb connect(String host, int port, int timeoutMs) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            s.setTcpNoDelay(true);
            AlasAdb a = new AlasAdb(s);
            a.send(A_CNXN, 0x01000001, 1024 * 1024, "host::\0".getBytes(StandardCharsets.UTF_8));
            Packet p = a.read();
            if (p.cmd == A_AUTH) throw new IOException("ADB 要求授权，请检查端口冲突");
            if (p.cmd != A_CNXN) throw new IOException("ADB 握手异常");
            a.banner = new String(p.data, StandardCharsets.UTF_8);
            return a;
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    static boolean isTinyDroid(String banner) {
        return banner.startsWith("device::") && (";" + banner.substring(8).replace("\0", "") + ";")
                .contains(";ro.product.device=tinydroid;");
    }

    void checkBoot() throws IOException {
        if (!isTinyDroid(banner)) throw new IOException("ADB 设备不是 TinyDroid，请检查端口占用");
        if (!"1".equals(shell("getprop sys.boot_completed", 2000).trim()))
            throw new IOException("客机尚未完成启动");
    }

    private static final class Packet {
        int cmd, arg0, arg1, len, crc;
        byte[] data;
    }

    private void send(int cmd, int a0, int a1, byte[] data) throws IOException {
        int len = data == null ? 0 : data.length;
        ByteBuffer h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(cmd).putInt(a0).putInt(a1).putInt(len).putInt(crc32(data)).putInt(~cmd);
        out.write(h.array());
        if (len > 0) out.write(data);
        out.flush();
    }

    private void readFully(byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) throw new IOException("adb connection closed");
            off += n;
        }
    }

    private Packet read() throws IOException {
        byte[] head = new byte[24];
        readFully(head);
        ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        Packet p = new Packet();
        p.cmd = b.getInt(); p.arg0 = b.getInt(); p.arg1 = b.getInt();
        p.len = b.getInt(); p.crc = b.getInt(); int magic = b.getInt();
        if (magic != ~p.cmd || p.len < 0 || p.len > 1024 * 1024) throw new IOException("bad adb packet");
        p.data = new byte[p.len];
        readFully(p.data);
        return p;
    }

    private static int crc32(byte[] data) {
        if (data == null) return 0;
        int crc = 0xffffffff;
        for (byte x : data) {
            crc ^= (x & 0xff);
            for (int i = 0; i < 8; i++) crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1));
        }
        return ~crc;
    }

    /** Runs `cmd` in the device's shell and returns its combined output. */
    String shell(String cmd) throws IOException {
        return shell(cmd, DEFAULT_TIMEOUT);
    }

    String shell(String cmd, int timeoutMs) throws IOException {
        String text = new String(request("shell:" + cmd, timeoutMs, 1024 * 1024), StandardCharsets.UTF_8);
        return text.replace("\r\n", "\n");
    }

    byte[] screenshot() throws IOException {
        return request("exec:screencap -p", 4000, 8 * 1024 * 1024);
    }

    private byte[] request(String service, int timeoutMs, int limit) throws IOException {
        int id = nextId++;
        sock.setSoTimeout(timeoutMs);
        send(A_OPEN, id, 0, (service + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream acc = new ByteArrayOutputStream();
        while (true) {
            Packet p = read();
            if (p.arg1 != id) throw new IOException("unexpected adb stream");
            if (p.cmd == A_WRTE) {
                if (acc.size() + p.len > limit) throw new IOException("adb response too large");
                acc.write(p.data);
                send(A_OKAY, id, p.arg0, null);
            } else if (p.cmd == A_CLSE) {
                send(A_CLSE, id, p.arg0, null);
                return acc.toByteArray();
            } else if (p.cmd != A_OKAY) {
                throw new IOException("unexpected adb command");
            }
        }
    }

    String shellTrim(String cmd) throws IOException {
        return shell(cmd).trim();
    }

    @Override public void close() {
        try { sock.close(); } catch (IOException ignored) {}
    }
}
