package com.droidbox.app;

import java.io.File;
import java.io.RandomAccessFile;

/** Silences the guest linker's "[vdso] unused DT entry" warning lines.
 *  The guest is Android 11 while the phone kernel is newer; Android 11's linker prints that warning to stderr on every
 *  process start, and adb's "shell:" stream merges stderr into stdout, which breaks MaaTouch's line-based handshake. */
final class LinkerPatch {
    private LinkerPatch() {}

    private static final long[] SITES = {0x33f74L, 0x33f94L, 0x33fa4L};
    private static final int[] ORIGINAL = {0x940068d2, 0x940068ca, 0x940068c6};
    private static final int NOP = 0xd503201f;

    static void apply(File guestRoot) {
        File f = new File(guestRoot, "system/apex/com.android.runtime/bin/linker64");
        if (!f.isFile()) return;
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
            for (int i = 0; i < SITES.length; i++) {
                raf.seek(SITES[i]);
                int cur = Integer.reverseBytes(raf.readInt());
                if (cur == NOP) continue;
                if (cur != ORIGINAL[i]) continue;  // unexpected linker build: leave it alone
                raf.seek(SITES[i]);
                raf.writeInt(Integer.reverseBytes(NOP));
            }
        } catch (Exception ignored) {
        }
    }
}
