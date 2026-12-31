package com.tinydroid.alas;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** TinyDroid discovers the Han fallback by filename under $HOME/.fonts on Unix. */
final class GuestFont {
    static final String NAME = "NotoSansSC-Regular.otf";
    private static final String SHA256 = "faa6c9df652116dde789d351359f3d7e5d2285a2b2a1f04a2d7244df706d5ea9";

    private static boolean valid(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false;
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        try (InputStream in = Files.newInputStream(path)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return SHA256.equals(String.format(Locale.ROOT, "%064x", new BigInteger(1, digest.digest())));
    }

    static void install(File home, InputStream asset) throws IOException {
        Path dir = home.toPath().resolve(".fonts");
        Files.createDirectories(dir);
        Path font = dir.resolve(NAME);
        if (valid(font)) return;
        Path pending = Files.createTempFile(dir, "install-", ".tmp");
        try {
            Files.copy(asset, pending, StandardCopyOption.REPLACE_EXISTING);
            if (!valid(pending)) throw new IOException("中文字体校验失败");
            Files.move(pending, font, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
    }
}
