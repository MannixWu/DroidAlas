package com.tinydroid.alas;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.HandlerThread;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

final class FrameBus {
    private static LocalSocket connect(Context c, String name) throws IOException {
        LocalSocket s = new LocalSocket();
        try {
            String path = new File(Guest.bus(c), name + ".sock").getPath();
            s.connect(new LocalSocketAddress(path, LocalSocketAddress.Namespace.FILESYSTEM));
            s.setSoTimeout(1800);
            return s;
        } catch (IOException e) { s.close(); throw e; }
    }

    static final class Capture implements AutoCloseable {
        private final LocalSocket socket;
        private final DataInputStream input;
        private final byte[] header = new byte[56];
        final ByteBuffer pixels;

        Capture(Context c) throws IOException {
            socket = connect(c, "capture");
            try {
                input = new DataInputStream(socket.getInputStream());
                byte[] mark = new byte[1];
                input.readFully(mark);
                FileDescriptor[] fds = socket.getAncillaryFileDescriptors();
                try {
                    if (mark[0] != 1 || fds == null || fds.length != 1)
                        throw new IOException("未收到共享画面");
                    try (FileInputStream stream = new FileInputStream(fds[0])) {
                        FileChannel channel = stream.getChannel();
                        if (channel.size() < FrameProtocol.BYTES) throw new IOException("共享画面过小");
                        pixels = channel.map(FileChannel.MapMode.READ_ONLY, 0, FrameProtocol.BYTES);
                    }
                } finally {
                    if (fds != null) for (FileDescriptor fd : fds) {
                        if (fd.valid()) try { Os.close(fd); } catch (ErrnoException ignored) {}
                    }
                }
            } catch (IOException | RuntimeException e) { socket.close(); throw e; }
        }

        long acquire() throws IOException {
            socket.getOutputStream().write(4);
            input.readFully(header);
            return FrameProtocol.sequence(header);
        }
        void release() throws IOException { socket.getOutputStream().write(5); }
        @Override public void close() throws IOException { socket.close(); }
    }

    // All input shares one connection so DOWN, MOVE and UP retain the same owner.
    private static final Handler worker;
    static {
        HandlerThread thread = new HandlerThread("tiny-input");
        thread.start();
        worker = new Handler(thread.getLooper());
    }
    private static final Object MOVE = new Object();
    private static LocalSocket control;
    private static final Runnable disconnect = () -> {
        if (control != null) try { control.close(); } catch (IOException ignored) {}
        control = null;
    };

    static void text(Context c, byte[] packet) {
        Context app = c.getApplicationContext();
        worker.post(() -> {
            try (LocalSocket s = connect(app, "input")) {
                DataInputStream in = new DataInputStream(s.getInputStream());
                if (in.readInt() != 0x494e5031) throw new IOException("INP1");
                s.getOutputStream().write(FrameProtocol.input(11, 0, 0, 0));
                if (in.readUnsignedByte() != 0 || in.readInt() != 0x54585431) throw new IOException("TXT1");
                s.getOutputStream().write(packet);
                if (in.readUnsignedByte() != 0) throw new IOException("input busy");
            } catch (IOException e) {
                app.getMainExecutor().execute(() -> android.widget.Toast.makeText(app,
                        "文字发送失败，请重新选中客机输入框", android.widget.Toast.LENGTH_SHORT).show());
            } finally {
                java.util.Arrays.fill(packet, (byte)0);
            }
        });
    }

    static void key(Context c, int code) {
        send(c, 6, 0, 0, code);
        send(c, 7, 0, 0, code);
    }

    static void send(Context c, int op, int x, int y, int key) {
        Context app = c.getApplicationContext();
        if (op == 2) worker.removeCallbacksAndMessages(MOVE);
        byte[] packet = FrameProtocol.input(op, x, y, key);
        worker.postDelayed(() -> {
            worker.removeCallbacks(disconnect);
            try {
                if (control == null) {
                    if (op == 2 || op == 3 || op == 4 || op == 7 || op == 8) return;
                    control = connect(app, "input");
                    if (new DataInputStream(control.getInputStream()).readInt() != 0x494e5031)
                        throw new IOException("缺少 INP1 握手");
                }
                control.getOutputStream().write(packet);
                int status = control.getInputStream().read();
                if (status != 0) throw new IOException("INP1 返回 " + status);
                worker.postDelayed(disconnect, 10000);
            } catch (IOException e) {
                disconnect.run();
                Log.w("TinyDroid", "输入中断", e);
            }
        }, op == 2 ? MOVE : null, 0);
    }
}
