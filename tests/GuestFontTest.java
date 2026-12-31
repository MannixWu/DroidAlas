package com.tinydroid.alas;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

/** Run with the signed APK to test the same font installer as the Android host. */
public final class GuestFontTest {
    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory("tiny-font-");
        Path fonts = home.resolve(".fonts");
        Path font = fonts.resolve("NotoSansSC-Regular.otf");
        try (ZipFile apk = new ZipFile(args[0])) {
            var entry = apk.getEntry("assets/fonts/" + GuestFont.NAME);
            try (InputStream in = apk.getInputStream(entry)) { GuestFont.install(home.toFile(), in); }
            if (Files.size(font) != entry.getSize()) throw new AssertionError("first install");

            // A valid cache must be usable without reading any asset bytes.
            GuestFont.install(home.toFile(), InputStream.nullInputStream());
            byte[] damaged = Files.readAllBytes(font);
            damaged[1234] ^= 1;
            Files.write(font, damaged);
            try {
                GuestFont.install(home.toFile(), new ByteArrayInputStream(new byte[]{1}));
                throw new AssertionError("accepted corrupt input");
            } catch (IOException expected) {
                if (!java.util.Arrays.equals(Files.readAllBytes(font), damaged))
                    throw new AssertionError("replaced cached file before validation");
            }
            try (InputStream in = apk.getInputStream(entry)) { GuestFont.install(home.toFile(), in); }
            try (InputStream in = apk.getInputStream(entry)) {
                if (!java.util.Arrays.equals(in.readAllBytes(), Files.readAllBytes(font)))
                    throw new AssertionError("cache repair");
            }
        } finally {
            Files.deleteIfExists(font);
            Files.deleteIfExists(fonts);
            Files.deleteIfExists(home);
        }
        System.out.println("Guest font install, reuse, rejection and repair OK");
    }
}
