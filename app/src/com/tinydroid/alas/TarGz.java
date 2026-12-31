package com.tinydroid.alas;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.EOFException;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;

/** Unpacks a .tar.gz (GNU tar format: folders, files, symlinks, long names) into a folder. */
final class TarGz {
    private TarGz() {}

    static void extract(InputStream raw, File dest) throws IOException, ErrnoException {
        try (GZIPInputStream in = new GZIPInputStream(raw, 1 << 16)) {
            byte[] head = new byte[512], buf = new byte[1 << 18];
            String longName = null, longLink = null;
            while (true) {
                if (!fill(in, head, 512)) return;
                if (head[0] == 0) return;  // end-of-archive block
                String name = text(head, 0, 100), link = text(head, 157, 100);
                int mode = parseOctal(head, 100, 8);
                long size = parseOctalLong(head, 124, 12), padding = -size & 511;
                char type = (char) head[156];
                if (type == 'L' || type == 'K') {
                    byte[] s = new byte[(int) (size + padding)];
                    fill(in, s, s.length);
                    if (type == 'L') longName = text(s, 0, s.length); else longLink = text(s, 0, s.length);
                    continue;
                }
                if (type == 'x' || type == 'g') {  // pax headers: skip
                    skip(in, size + padding);
                    continue;
                }
                if (longName != null) name = longName;
                if (longLink != null) link = longLink;
                longName = longLink = null;
                if (("/" + name + "/").contains("/../")) throw new IOException("bad name " + name);
                String path = dest + "/" + name;
                if (type == '5') {
                    new File(path).mkdirs();
                } else if (type == '2') {
                    File f = new File(path);
                    f.getParentFile().mkdirs();
                    try { Os.symlink(link, path); } catch (ErrnoException e) {
                        if (!new File(path).exists()) throw e;
                    }
                } else if (type == '0' || type == 0) {
                    File f = new File(path);
                    f.getParentFile().mkdirs();
                    FileDescriptor fd = Os.open(path, OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_TRUNC,
                            (mode & 0755) | 0600);
                    try {
                        for (long left = size; left > 0; ) {
                            int n = (int) Math.min(left, buf.length);
                            fill(in, buf, n);
                            for (int done = 0; done < n; ) done += Os.write(fd, buf, done, n - done);
                            left -= n;
                        }
                    } finally {
                        Os.close(fd);
                    }
                    try { Os.chmod(path, mode & 07777); } catch (ErrnoException ignored) {}
                    if (padding > 0) skip(in, padding);
                } else {
                    skip(in, size + padding);  // hard links and other types are skipped
                }
            }
        }
    }

    private static boolean fill(InputStream in, byte[] b, int n) throws IOException {
        int got = 0;
        while (got < n) {
            int r = in.read(b, got, n - got);
            if (r < 0) {
                if (got == 0) return false;
                throw new EOFException("tar truncated");
            }
            got += r;
        }
        return true;
    }

    private static void skip(InputStream in, long n) throws IOException {
        long left = n;
        while (left > 0) {
            long s = in.skip(left);
            if (s <= 0) {
                if (in.read() < 0) return;
                s = 1;
            }
            left -= s;
        }
    }

    private static String text(byte[] b, int at, int most) {
        int n = 0;
        while (n < most && at + n < b.length && b[at + n] != 0) n++;
        return new String(b, at, n);
    }

    private static int parseOctal(byte[] b, int at, int len) {
        int v = 0, i = at, end = at + len;
        while (i < end && (b[i] == ' ' || b[i] == 0)) i++;
        for (; i < end; i++) {
            char c = (char) (b[i] & 0xff);
            if (c < '0' || c > '7') break;
            v = (v << 3) + (c - '0');
        }
        return v;
    }

    private static long parseOctalLong(byte[] b, int at, int len) {
        if ((b[at] & 0x80) != 0) {  // base-256 (big number)
            long v = 0;
            for (int i = 1; i < len; i++) v = (v << 8) | (b[at + i] & 0xff);
            return v;
        }
        long v = 0;
        int i = at, end = at + len;
        while (i < end && (b[i] == ' ' || b[i] == 0)) i++;
        for (; i < end; i++) {
            char c = (char) (b[i] & 0xff);
            if (c < '0' || c > '7') break;
            v = (v << 3) + (c - '0');
        }
        return v;
    }
}
