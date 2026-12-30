package com.droidbox.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** A very small adb client: just enough to run `adb shell` commands against a local, no-auth adbd. */
final class AlasAdb implements AutoCloseable {
    private static final int A_CNXN = 0x4e584e43, A_AUTH = 0x48545541, A_OPEN = 0x4e45504f,
            A_OKAY = 0x59414b4f, A_CLSE = 0x45534c43, A_WRTE = 0x45545257;
    private static final int DEFAULT_TIMEOUT = 15000;

    private final Socket sock;
    private final InputStream in;
    private final OutputStream out;
    private int nextId = 1;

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
            while (true) {
                Packet p = a.read();
                if (p.cmd == A_CNXN) return a;
                if (p.cmd == A_AUTH) throw new IOException("adb closed: auth requested");
            }
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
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
        if (magic != ~p.cmd) throw new IOException("bad adb packet");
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
        int id = nextId++;
        sock.setSoTimeout(timeoutMs);
        send(A_OPEN, id, 0, ("shell:" + cmd + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream acc = new ByteArrayOutputStream();
        int remote = 0;
        while (true) {
            Packet p = read();
            if (p.cmd == A_OKAY) {
                remote = p.arg0;
            } else if (p.cmd == A_WRTE) {
                acc.write(p.data);
                send(A_OKAY, id, p.arg0, null);
            } else if (p.cmd == A_CLSE) {
                send(A_CLSE, id, p.arg0, null);
                break;
            }
        }
        // drop the guest linker's "WARNING: linker: ..." noise lines
        StringBuilder out = new StringBuilder();
        for (String line : acc.toString("UTF-8").split("\n")) {
            if (line.startsWith("WARNING: linker")) continue;
            out.append(line).append('\n');
        }
        return out.toString();
    }

    String shellTrim(String cmd) throws IOException {
        return shell(cmd).trim();
    }

    @Override public void close() {
        try { sock.close(); } catch (IOException ignored) {}
    }
}
