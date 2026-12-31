package com.tinydroid.alas;

import java.io.IOException;
import java.nio.ByteBuffer;

/** ReDawnDroid FB02 and INP1 use network byte order. */
final class FrameProtocol {
    static final int WIDTH = 1280, HEIGHT = 720, BYTES = WIDTH * HEIGHT * 3;
    static long sequence(byte[] header) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(header);
        if (header.length != 56 || b.getInt() != 0x46423032 || b.getInt() != WIDTH || b.getInt() != HEIGHT
                || b.getInt() != 3 || b.getInt() != WIDTH * 4 || b.getInt() != 0) {
            throw new IOException("不兼容的 FrameBus 画面格式");
        }
        return b.getLong();
    }

    static byte[] input(int op, int x, int y, int key) {
        return ByteBuffer.allocate(8).put((byte)op).put((byte)0).putShort((short)x)
                .putShort((short)y).putShort((short)key).array();
    }

    static byte[] text(String value) {
        byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > 4096 || value.indexOf(0) >= 0)
            throw new IllegalArgumentException("请输入 1 到 4096 字节的有效文字");
        return ByteBuffer.allocate(8 + bytes.length).putInt(12 << 24).putInt(bytes.length).put(bytes).array();
    }

    static final class Viewport {
        final int left, top, width, height;
        Viewport(int w, int h) {
            double scale = Math.min(w / (double)WIDTH, h / (double)HEIGHT);
            width = Math.max(1, (int)Math.round(WIDTH * scale));
            height = Math.max(1, (int)Math.round(HEIGHT * scale));
            left = (w - width) / 2;
            top = (h - height) / 2;
        }
        boolean contains(float x, float y) {
            return x >= left && x < left + width && y >= top && y < top + height;
        }
        int x(float x) { return Math.max(0, Math.min(WIDTH - 1, (int)((x - left) * WIDTH / width))); }
        int y(float y) { return Math.max(0, Math.min(HEIGHT - 1, (int)((y - top) * HEIGHT / height))); }
    }
}
