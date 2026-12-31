package com.tinydroid.alas;

import android.content.Context;
import android.content.res.AssetManager;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Runs ALAS (upstream, unmodified) inside a proot Ubuntu rootfs and its OCR helper server. */
final class AlasProot {
    interface Sink { void accept(String s); }

    static final int OCR_PORT = 22268;

    static final String ALAS_REPO = "https://github.com/LmeSzinc/AzurLaneAutoScript.git";
    /** GitHub first; the two ghproxy mirrors are only tried when the direct clone fails. */
    static final String[] ALAS_MIRRORS = {
            ALAS_REPO,
            "https://gh-proxy.com/" + ALAS_REPO,
            "https://ghproxy.net/" + ALAS_REPO,
    };

    private final Context ctx;
    private final Sink log, status;
    private final File filesDir, rootfsDir, homeDir, prootTmp, shmDir;
    /** ALAS source tree, on shared storage so the user can see it: Android/data/<pkg>/files/alas-src */
    private final File extAlasDir;
    private final String libDir;
    private final List<Process> processes = new ArrayList<>();

    AlasProot(Context c, Sink log, Sink status) {
        this.ctx = c;
        this.log = log;
        this.status = status;
        this.filesDir = c.getFilesDir();
        this.rootfsDir = new File(filesDir, "alas/rootfs");
        this.homeDir = new File(filesDir, "alas/home");
        this.prootTmp = new File(filesDir, "proot-tmp");
        this.shmDir = new File(filesDir, "alas/shm");
        File ext = c.getExternalFilesDir(null);
        if (ext == null) ext = filesDir;
        this.extAlasDir = new File(ext, "alas-src");
        this.libDir = c.getApplicationInfo().nativeLibraryDir;
    }

    private void log(String s) { this.log.accept(s); }

    private void status(String s) { this.status.accept(s); }

    private static String readAsset(Context c, String name) {
        try (InputStream in = c.getAssets().open(name)) {
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (IOException e) {
            return "";
        }
    }

    /** Unpacks the bundled rootfs (first run / new rootfs version) and makes sure the dirs exist. */
    void ensureRootfs() throws Exception {
        homeDir.mkdirs();
        prootTmp.mkdirs();
        shmDir.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        shmDir.setReadable(true, false);
        //noinspection ResultOfMethodCallIgnored
        shmDir.setWritable(true, false);
        //noinspection ResultOfMethodCallIgnored
        shmDir.setExecutable(true, false);
        String want = readAsset(ctx, "rootfs.id");
        File mark = new File(filesDir, "alas/rootfs.id");
        String have = mark.exists() ? new String(Files.readAllBytes(mark.toPath()), StandardCharsets.UTF_8).trim() : "";
        if (rootfsDir.exists() && !want.isEmpty() && want.equals(have)) {
            log("ALAS rootfs already unpacked (" + want + ")");
            return;
        }
        rescueAlasConfig(new File(rootfsDir, "opt/alas/config"));
        log("unpacking ALAS rootfs (first run, this takes a few minutes)...");
        status.accept("Unpacking ALAS rootfs...");
        deleteTree(rootfsDir);
        rootfsDir.mkdirs();
        long t0 = System.currentTimeMillis();
        try (InputStream in = ctx.getAssets().open("rootfs.tar.gz")) {
            TarGz.extract(in, rootfsDir);
        }
        Files.write(mark.toPath(), want.getBytes(StandardCharsets.UTF_8));
        log("ALAS rootfs unpacked in " + ((System.currentTimeMillis() - t0) / 1000) + "s");
    }

    /** Unpacks the rootfs if needed, writes DNS and makes sure ALAS source is present (pulls if missing). */
    void prepare() throws Exception {
        ensureRootfs();
        writeResolvConf();
        ensureAlas();
    }

    /** Pulls ALAS again from GitHub (or the mirrors), keeping the saved config. */
    void repullAlas() throws Exception {
        ensureRootfs();
        writeResolvConf();
        pullAlas();
        seedConfig();
    }

    /** Where the ALAS source came from (shown in the settings page); empty if unknown. */
    String alasOrigin() {
        try {
            File f = new File(filesDir, "alas-source.txt");
            if (!f.isFile()) return "";
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    private void setAlasOrigin(String s) {
        try {
            Files.write(new File(filesDir, "alas-source.txt").toPath(), s.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) { }
    }

    /** Stop before replacing the source if a user configuration cannot be backed up. */
    private void rescueAlasConfig(File oldCfg) throws IOException {
        if (!oldCfg.isDirectory()) return;
        File dst = new File(filesDir, "alas/rescued-config");
        dst.mkdirs();
        File[] fs = oldCfg.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (!f.isFile() || n.startsWith("template") || !(n.endsWith(".json") || n.equals("deploy.yaml"))) continue;
            Files.copy(f.toPath(), new File(dst, n).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            log("rescued ALAS config " + n);
        }
    }

    /** DNS for the proot env: git / pip need working name resolution. */
    void writeResolvConf() {
        try {
            StringBuilder sb = new StringBuilder();
            try {
                android.net.ConnectivityManager cm =
                        (android.net.ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
                android.net.Network net = cm == null ? null : cm.getActiveNetwork();
                android.net.LinkProperties lp = net == null ? null : cm.getLinkProperties(net);
                if (lp != null) {
                    for (java.net.InetAddress a : lp.getDnsServers()) {
                        String ip = a.getHostAddress();
                        if (ip == null || ip.isEmpty() || ip.indexOf(':') >= 0) continue;   // link-local v6 hangs glibc
                        sb.append("nameserver ").append(ip).append('\n');
                    }
                }
            } catch (Throwable ignored) { }
            sb.append("nameserver 223.5.5.5\nnameserver 119.29.29.29\n");
            sb.append("options timeout:2 attempts:2\n");
            Files.write(new File(rootfsDir, "etc/resolv.conf").toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
            File hosts = new File(rootfsDir, "etc/hosts");
            if (!hosts.isFile() || hosts.length() == 0) {
                Files.write(hosts.toPath(), "127.0.0.1 localhost\n".getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable t) {
            log("resolv.conf: " + t);
        }
    }

    /** True when the ALAS source tree is present (gui.py is there). */
    boolean alasInstalled() {
        return new File(extAlasDir, "gui.py").isFile();
    }

    File alasDir() {
        return extAlasDir;
    }

    private void ensureAlas() throws Exception {
        if (!alasInstalled()) {
            pullAlas();
        } else {
            log("ALAS source: " + extAlasDir);
        }
        seedConfig();
    }

    /** Clones ALAS (shallow) into Android/data; tries GitHub, then the ghproxy mirrors, twice each. */
    void pullAlas() throws Exception {
        rescueAlasConfig(new File(extAlasDir, "config"));
        log("pulling ALAS from GitHub into " + extAlasDir);
        status.accept("Pulling ALAS from GitHub...");
        int code = -1;
        for (String mirror : ALAS_MIRRORS) {
            String label = mirror.equals(ALAS_REPO) ? "GitHub"
                    : mirror.substring(0, mirror.indexOf('/', 8));
            for (int attempt = 1; attempt <= 2; attempt++) {
                clearDir(extAlasDir);
                extAlasDir.mkdirs();
                List<String> cmd = new ArrayList<>(prootBase());
                cmd.add("-w");
                cmd.add("/opt");
                cmd.add("/usr/bin/git");
                cmd.add("clone");
                cmd.add("--depth");
                cmd.add("1");
                cmd.add("--progress");
                cmd.add(mirror);
                cmd.add("/opt/alas");
                Process p = spawn("git", cmd, new File(rootfsDir, "opt"));
                code = p.waitFor();
                if (code == 0 && alasInstalled()) {
                    log("ALAS cloned from " + label);
                    setAlasOrigin(label);
                    return;
                }
                log("git clone from " + label + " failed (exit " + code + ")");
                clearDir(extAlasDir);
                if (attempt < 2) Thread.sleep(2000);
            }
        }
        throw new IOException("git clone ALAS failed (exit " + code + ")");
    }

    /**
     * Replaces the ALAS source with the contents of a user-supplied package:
     * a .zip or .tar.gz of the AzurLaneAutoScript repository (from GitHub "Download ZIP" or a local copy).
     */
    void importAlasArchive(File archive, String displayName) throws Exception {
        log("importing ALAS source package: " + displayName);
        status.accept("Importing ALAS source...");
        File tmp = new File(filesDir, "alas-import-tmp");
        deleteTree(tmp);
        tmp.mkdirs();
        byte[] magic = new byte[4];
        try (InputStream in = new FileInputStream(archive)) {
            //noinspection ResultOfMethodCallIgnored
            in.read(magic);
        }
        try (InputStream in = new BufferedInputStream(new FileInputStream(archive), 1 << 16)) {
            if (magic[0] == 'P' && magic[1] == 'K') {
                unzip(in, tmp);
            } else if ((magic[0] & 0xff) == 0x1f && (magic[1] & 0xff) == 0x8b) {
                TarGz.extract(in, tmp);
            } else {
                throw new IOException("不是 .zip 或 .tar.gz 文件");
            }
        }
        File root = findAlasRoot(tmp, 0);
        if (root == null) {
            deleteTree(tmp);
            throw new IOException("压缩包内没有找到 gui.py（需要 AzurLaneAutoScript 源码包）");
        }
        rescueAlasConfig(new File(extAlasDir, "config"));
        clearDir(extAlasDir);
        extAlasDir.mkdirs();
        copyTree(root, extAlasDir);
        deleteTree(tmp);
        log("ALAS source imported from " + displayName);
        setAlasOrigin("导入 " + displayName);
        seedConfig();
    }

    private static boolean isDir(File f) { return f.isDirectory(); }

    /** The archive may wrap everything in one top folder (e.g. AzurLaneAutoScript-master/). */
    private static File findAlasRoot(File dir, int depth) {
        if (new File(dir, "gui.py").isFile()) return dir;
        if (depth >= 3) return null;
        File[] kids = dir.listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (!isDir(k) || ".git".equals(k.getName())) continue;
            File found = findAlasRoot(k, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private static void copyTree(File src, File dst) throws IOException {
        File[] kids = src.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            File target = new File(dst, k.getName());
            if (k.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                target.mkdirs();
                copyTree(k, target);
            } else if (k.isFile()) {
                Files.copy(k.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            // symlinks are rare in the ALAS tree; Java copying would follow them, skip dangling ones
        }
    }

    private static void unzip(InputStream raw, File dest) throws IOException {
        byte[] buf = new byte[1 << 16];
        try (ZipInputStream zin = new ZipInputStream(raw)) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName();
                if (name.startsWith("/") || ("/" + name + "/").contains("/../")) continue;
                File f = new File(dest, name);
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    f.mkdirs();
                    continue;
                }
                File parent = f.getParentFile();
                if (parent != null) //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                try (FileOutputStream out = new FileOutputStream(f)) {
                    int n;
                    while ((n = zin.read(buf)) > 0) out.write(buf, 0, n);
                }
            }
        }
    }

    private static void clearDir(File dir) throws IOException {
        File[] kids = dir.isDirectory() ? dir.listFiles() : null;
        if (kids != null) for (File k : kids) deleteTree(k);
    }

    /** Puts the bridge config in place: rescued user config first, then the bundled seeds. */
    private void seedConfig() throws IOException {
        File cfg = new File(extAlasDir, "config");
        cfg.mkdirs();
        File seed = new File(rootfsDir, "opt/alas-seed/config");
        boolean gotAlasJson = false;
        File rescued = new File(filesDir, "alas/rescued-config");
        File[] fs = rescued.isDirectory() ? rescued.listFiles() : null;
        if (fs != null) {
            for (File f : fs) {
                String n = f.getName();
                if (n.startsWith("template") || !(n.endsWith(".json") || n.equals("deploy.yaml"))) continue;
                File target = new File(cfg, n);
                // never overwrite a config ALAS is using: the user's edits (and ALAS's own saves)
                // live in extAlasDir/config and must survive app restarts
                if (target.exists()) continue;
                Files.copy(f.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                if (n.equals("alas.json")) gotAlasJson = true;
                log("restored ALAS config " + n);
            }
        }
        if (!gotAlasJson && !new File(cfg, "alas.json").exists()) {
            // The release rootfs still ships the old guest's MaaTouch defaults.
            try (InputStream in = ctx.getAssets().open("alas.json")) {
                Files.copy(in, new File(cfg, "alas.json").toPath());
            }
            log("seeded alas.json");
        }
        if (!new File(cfg, "deploy.yaml").exists()) {
            Files.copy(new File(seed, "deploy.yaml").toPath(), new File(cfg, "deploy.yaml").toPath());
            log("seeded deploy.yaml (updater enabled)");
        }
    }

    /** Only migrate the serial that this app supplied. Preserve custom devices and methods. */
    boolean syncGuestSerial() throws IOException {
        File f = new File(extAlasDir, "config/alas.json");
        if (!f.isFile()) return false;
        android.content.SharedPreferences prefs = ctx.getSharedPreferences("tiny_guest", Context.MODE_PRIVATE);
        String target = AlasAdb.serial();
        try {
            org.json.JSONObject root = new org.json.JSONObject(
                    new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            org.json.JSONObject emu = root.getJSONObject("Alas").getJSONObject("Emulator");
            String old = emu.optString("Serial");
            if (!old.equals(target)) {
                if (!AlasAdb.managedSerial(old, prefs.getString("managed", ""))) {
                    log("保留自定义设备地址，需要切换到客机时请在设置中写入 ADB 地址");
                    return false;
                }
                emu.put("Serial", target);
                File tmp = File.createTempFile("alas-", ".tmp", f.getParentFile());
                try {
                    Files.write(tmp.toPath(), root.toString(2).getBytes(StandardCharsets.UTF_8));
                    Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                } finally { Files.deleteIfExists(tmp.toPath()); }
                log("已同步 ALAS 设备地址 " + target);
            }
            prefs.edit().putString("managed", target).apply();
            return !old.equals(target);
        } catch (org.json.JSONException e) {
            throw new IOException("无法读取 ALAS 设备配置，原文件已保留", e);
        }
    }

    private static void deleteTree(File f) throws IOException {
        if (Files.isSymbolicLink(f.toPath())) {
            Files.deleteIfExists(f.toPath());
            return;
        }
        if (!f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        Files.deleteIfExists(f.toPath());
    }

    private List<String> prootBase() {
        List<String> cmd = new ArrayList<>();
        cmd.add(libDir + "/libproot.so");
        cmd.add("-r");
        cmd.add(rootfsDir.getAbsolutePath());
        cmd.add("-b");
        cmd.add("/dev");
        cmd.add("-b");
        cmd.add("/proc");
        cmd.add("-b");
        cmd.add("/sys");
        cmd.add("-b");
        cmd.add(extAlasDir.getAbsolutePath() + ":/opt/alas");
        // multiprocessing semaphores need /dev/shm; the phone's /dev has none (and -b /dev hides ours).
        cmd.add("-b");
        cmd.add(shmDir.getAbsolutePath() + ":/dev/shm");
        return cmd;
    }

    private ProcessBuilder builder(List<String> cmd, File cwd) {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(cwd);
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.clear();
        env.put("LD_LIBRARY_PATH", libDir);
        env.put("PROOT_LOADER", libDir + "/libproot-loader.so");
        env.put("PROOT_TMP_DIR", prootTmp.getAbsolutePath());
        env.put("TMPDIR", "/tmp");
        env.put("HOME", "/root");
        env.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        env.put("LANG", "C.UTF-8");
        env.put("TZ", "CST-8");
        env.put("PYTHONUNBUFFERED", "1");
        return pb;
    }

    private Process spawn(String name, List<String> cmd, File cwd) throws IOException {
        log("starting " + name);
        Process p = builder(cmd, cwd).start();
        processes.add(p);
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) log("[" + name + "] " + line);
            } catch (IOException e) {
                log("[" + name + "] reader: " + e.getMessage());
            }
            try {
                int c = p.waitFor();
                log("[" + name + "] exited with " + c);
            } catch (InterruptedException ignored) {}
        }, "alas-log-" + name);
        t.setDaemon(true);
        t.start();
        return p;
    }

    void start() throws IOException {
        syncGuestSerial();
        // 1) OCR helper server (outside the ALAS tree; ALAS connects to it via UseOcrServer)
        List<String> ocr = new ArrayList<>(prootBase());
        ocr.add("-w");
        ocr.add("/opt/alas-ocr");
        ocr.add("/usr/bin/python3");
        ocr.add("/opt/alas-ocr/server.py");
        ocr.add("--port");
        ocr.add(String.valueOf(OCR_PORT));
        ocrProc = spawn("ocr", ocr, new File(rootfsDir, "opt/alas-ocr"));

        // 2) upstream ALAS WebUI (gui.py), via our reload launcher (ALAS itself untouched)
        List<String> gui = new ArrayList<>(prootBase());
        gui.add("-w");
        gui.add("/opt/alas");
        gui.add("/usr/bin/python3");
        gui.add("/opt/alas-run/gui_with_reload.py");
        guiProc = spawn("alas", gui, new File(rootfsDir, "opt/alas"));
    }

    private Process ocrProc, guiProc;

    /** Stops the ALAS WebUI + OCR server (used before re-importing the source or re-pulling it). */
    void stopWebui() {
        stopScheduler();
        kill(guiProc);
        guiProc = null;
        kill(ocrProc);
        ocrProc = null;
        // proot forks children (the reload launcher forks its uvicorn child); make sure the ports are freed
        killByCmdline("/opt/alas-run/gui_with_reload.py");
        killByCmdline("/opt/alas-run/runner.py");
        killByCmdline("/opt/alas-ocr/server.py");
        try { Thread.sleep(800); } catch (InterruptedException ignored) { }
    }

    /** True when the ALAS WebUI launcher (gui_with_reload.py) is still among our processes. */
    boolean webuiAlive() {
        File[] procs = new File("/proc").listFiles();
        if (procs == null) return false;
        for (File d : procs) {
            String n = d.getName();
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            try {
                String cmd = new String(Files.readAllBytes(new File(d, "cmdline").toPath()), StandardCharsets.UTF_8);
                if (cmd.contains("gui_with_reload.py")) return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /** Kills this uid's leftover processes whose command line contains marker (we cannot use pkill). */
    private static void killByCmdline(String marker) {
        File[] procs = new File("/proc").listFiles();
        if (procs == null) return;
        for (File d : procs) {
            String n = d.getName();
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            try {
                String cmd = new String(Files.readAllBytes(new File(d, "cmdline").toPath()), StandardCharsets.UTF_8);
                if (!cmd.contains(marker)) continue;
                int pid = Integer.parseInt(n);
                if (pid != android.os.Process.myPid()) android.os.Process.sendSignal(pid, android.os.Process.SIGNAL_KILL);
            } catch (Throwable ignored) { }
        }
    }

    private static void kill(Process p) {
        if (p == null) return;
        p.destroy();
        try {
            if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
            p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            p.destroyForcibly();
        }
    }

    /** Hard stop of a scheduler started outside the WebUI (old runner.py) or left behind. */
    void stopScheduler() {
        killByCmdline("/opt/alas-run/runner.py");
    }
}
