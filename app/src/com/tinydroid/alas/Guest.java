package com.tinydroid.alas;

import android.content.Context;
import android.net.Uri;
import android.system.ErrnoException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** One private Android host. Only the runtime is replaced by image updates. */
final class Guest {
    private static volatile Process process;
    private final Context context;
    private final File base, runtime, storage, marker, log, game;
    private final String executable;

    Guest(Context c) {
        context = c.getApplicationContext();
        base = new File(c.getFilesDir(), "tiny");
        runtime = new File(base, "runtime");
        storage = new File(base, "storage");
        marker = new File(base, "alive");
        log = new File(base, "host.log");
        game = new File(base, "game.apk");
        executable = c.getApplicationInfo().nativeLibraryDir + "/libtinydroid.so";
    }

    static File bus(Context c) { return new File(c.getFilesDir(), "tiny/bus"); }

    static boolean running() {
        Process p = process;
        return p != null && p.isAlive();
    }

    private static void deleteRuntime(File dir) throws IOException {
        File[] children = Files.isSymbolicLink(dir.toPath()) ? null : dir.listFiles();
        if (children != null) for (File f : children) deleteRuntime(f);
        Files.deleteIfExists(dir.toPath());
    }

    private void install() throws IOException {
        byte[] id = new byte[64];
        try (java.io.DataInputStream in = new java.io.DataInputStream(context.getAssets().open("tiny.id"))) {
            in.readFully(id);
        }
        File version = new File(runtime, "version");
        if (version.isFile() && Arrays.equals(Files.readAllBytes(version.toPath()), id)
                && new File(runtime, "image/system/framework/tinydroid.dex").isFile()) return;
        File pending = new File(base, "installing");
        deleteRuntime(pending);
        Files.createDirectories(pending.toPath());
        try (InputStream in = context.getAssets().open("tiny.tgz")) {
            TarGz.extract(in, pending);
        } catch (ErrnoException e) { throw new IOException(e); }
        for (String path : new String[]{"system/framework/tinydroid.dex", "system/app/home.apk",
                "apex/com.android.i18n/etc/icu/translit66l.dat"}) {
            if (!new File(pending, "image/" + path).isFile()) throw new IOException("运行时不完整 " + path);
        }
        Files.write(new File(pending, "version").toPath(), id);
        deleteRuntime(runtime);
        Files.move(pending.toPath(), runtime.toPath(), StandardCopyOption.ATOMIC_MOVE);
    }

    void start() throws IOException {
        synchronized (Guest.class) {
            if (running()) return;
            Files.createDirectories(storage.toPath());
            install();
            // The image can be cached across upgrades. Always check the private host font separately.
            try (InputStream font = context.getAssets().open("fonts/" + GuestFont.NAME)) {
                GuestFont.install(base, font);
            }
            android.content.SharedPreferences prefs = context.getSharedPreferences("tiny_guest", Context.MODE_PRIVATE);
            AlasAdb.port = AlasAdb.availablePort(prefs.getInt("port", AlasAdb.DEFAULT_PORT));
            ArrayList<String> args = new ArrayList<>(Arrays.asList(executable,
                    "--sys", new File(runtime, "image").getPath(), "--data", storage.getPath(),
                    "--framebus", bus(context).getPath(), "--adb", String.valueOf(AlasAdb.port),
                    "--net", "--no-stats", "--no-login-scan", "--locale", "zh-CN",
                    "--gl", "auto", "--azl-fps", "30,15"));
            if (game.isFile()) { args.add("--app"); args.add(game.getPath()); }
            Files.write(marker.toPath(), new byte[0]);
            ProcessBuilder pb = new ProcessBuilder(args).directory(base).redirectErrorStream(true).redirectOutput(log);
            pb.environment().put("TINYDROID_LIFETIME", marker.getPath());
            pb.environment().put("HOME", base.getPath());
            pb.environment().remove("TINYDROID_NOFONTS");
            pb.environment().put("TMPDIR", context.getCacheDir().getPath());
            process = pb.start();
            prefs.edit().putInt("port", AlasAdb.port).apply();
            process.getOutputStream().close();
        }
    }

    void stop() throws IOException, InterruptedException {
        synchronized (Guest.class) {
            Files.deleteIfExists(marker.toPath());
            Process p = process;
            if (p != null && !p.waitFor(12, TimeUnit.SECONDS)) {
                throw new IOException("TinyDroid 仍在保存数据，暂未重启");
            }
            process = null;
        }
    }

    String failure() {
        Process p = process;
        String message = "TinyDroid 已退出" + (p != null && !p.isAlive() ? " (" + p.exitValue() + ")" : "");
        try (RandomAccessFile f = new RandomAccessFile(log, "r")) {
            byte[] tail = new byte[(int)Math.min(1024, f.length())];
            f.seek(f.length() - tail.length);
            f.readFully(tail);
            return message + "\n" + new String(tail).trim();
        } catch (IOException e) { return message; }
    }

    // Only a user-selected standalone APK is exposed. Guest storage lives outside the APK.
    String importGame(Uri uri) throws IOException {
        Files.createDirectories(base.toPath());
        File temp = new File(base, "incoming.apk");
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("无法打开 APK");
            Files.copy(in, temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
            android.content.pm.PackageInfo info = context.getPackageManager().getPackageArchiveInfo(temp.getPath(), 0);
            if (info == null || info.applicationInfo == null) throw new IOException("请选择完整的单文件 APK");
            Files.move(temp.toPath(), game.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return info.packageName;
        } finally {
            Files.deleteIfExists(temp.toPath());
        }
    }
}
