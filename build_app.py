#!/usr/bin/env python3
"""Build TinyAlas with a staged Android TinyDroid host, JDK 17, SDK and NDK."""
import glob
import os
import shutil
import secrets
import subprocess
import sys
import zipfile

from tools import guest_font

ROOT = os.path.dirname(os.path.abspath(__file__))
APP = os.path.join(ROOT, "app")
OUT = os.path.join(ROOT, "build")
DIST = os.path.join(ROOT, "outputs")
APK_NAME = "TinyAlas-0.6.3.apk"
VERSION_CODE = "40"
VERSION_NAME = "0.6.3-tiny.3"
EXE = ".exe" if os.name == "nt" else ""


def find_java_home():
    cands = [os.environ.get("JAVA_HOME"), os.path.join(ROOT, "toolchain", "jdk17")]
    for c in cands:
        if not c:
            continue
        for h in [c] + sorted(glob.glob(os.path.join(c, "jdk*")), reverse=True):
            if os.path.isfile(os.path.join(h, "bin", "javac" + EXE)):
                return h
    sys.exit("JDK 17 not found: set JAVA_HOME")


def find_sdk():
    for c in (os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"), os.path.join(ROOT, "toolchain", "sdk")):
        if c and os.path.isdir(os.path.join(c, "build-tools")):
            return c
    sys.exit("Android SDK not found: set ANDROID_HOME")


def newest(paths):
    return sorted(paths, key=lambda p: os.path.basename(p))[-1]


def run(cmd, **kw):
    print(">", " ".join(str(c) for c in cmd)[:200])
    r = subprocess.run(cmd, **kw)
    if r.returncode != 0:
        sys.exit("failed: %s" % (cmd[0],))
    return r


def main():
    if not guest_font.FONT.is_file():
        sys.exit("Missing Noto Sans SC. Run python tools/fetch-deps.py")
    guest_font.verify()
    java_home = find_java_home()
    sdk = find_sdk()
    bindir = os.path.join(java_home, "bin")
    javac = os.path.join(bindir, "javac" + EXE)
    java = os.path.join(bindir, "java" + EXE)
    keytool = os.path.join(bindir, "keytool" + EXE)
    bt = newest(glob.glob(os.path.join(sdk, "build-tools", "*")))
    jar = os.path.join(sdk, "platforms", "android-36", "android.jar")

    tiny = os.path.join(OUT, "tiny")
    for path in [os.path.join(tiny, f) for f in ("tiny.tgz", "tiny.id", "libtinydroid.so")] + [
            os.path.join(APP, "assets", "rootfs.tar.gz"), jar]:
        if not os.path.isfile(path):
            sys.exit(f"missing {path} — see docs/tinydroid.md")
    ndk = os.environ.get("ANDROID_NDK_HOME") or newest(glob.glob(os.path.join(sdk, "ndk", "*")))
    clang = newest(glob.glob(os.path.join(ndk, "toolchains", "llvm", "prebuilt", "*", "bin", "clang" + EXE)))
    run([clang, "--target=aarch64-linux-android30", "-O3", "-Wall", "-Werror", "-shared", "-fPIC",
         "-Wl,-z,max-page-size=16384", "-Wl,--no-undefined", os.path.join(APP, "jni", "frame.c"),
         "-ljnigraphics", "-o", os.path.join(tiny, "libframe.so")])

    os.makedirs(OUT, exist_ok=True)
    os.makedirs(DIST, exist_ok=True)
    res_zip = os.path.join(OUT, "res.zip")
    base_apk = os.path.join(OUT, "base.apk")
    gen = os.path.join(OUT, "gen")
    classes = os.path.join(OUT, "classes")
    dexdir = os.path.join(OUT, "dex")
    for d in (gen, classes, dexdir):
        shutil.rmtree(d, ignore_errors=True)
    os.makedirs(classes)
    os.makedirs(dexdir)

    # 1. resources
    run([os.path.join(bt, "aapt2" + EXE), "compile", "--dir", os.path.join(APP, "res"), "-o", res_zip])

    # 2. link manifest + resources + assets
    link = [os.path.join(bt, "aapt2" + EXE), "link", "-I", jar,
            "--manifest", os.path.join(APP, "AndroidManifest.xml"),
            "-o", base_apk, res_zip, "--java", gen,
            "--min-sdk-version", "30", "--target-sdk-version", "28",
            "--version-code", VERSION_CODE, "--version-name", VERSION_NAME]
    if os.path.exists(base_apk):
        os.remove(base_apk)
    run(link)

    # 3. javac
    sources = sorted(glob.glob(os.path.join(APP, "src", "**", "*.java"), recursive=True))
    sources += sorted(glob.glob(os.path.join(gen, "**", "*.java"), recursive=True))
    run([javac, "-Xlint:-options", "-encoding", "UTF-8", "--release", "17",
         "-cp", jar, "-d", classes] + sources)

    # 4. d8
    class_files = sorted(glob.glob(os.path.join(classes, "**", "*.class"), recursive=True))
    run([java, "-Xmx2g", "-cp", os.path.join(bt, "lib", "d8.jar"),
         "com.android.tools.r8.D8", "--release", "--min-api", "30", "--lib", jar,
         "--output", dexdir] + class_files)

    # 5. add classes.dex + lib/ into the apk (stored, not compressed)
    libdir = os.path.join(APP, "lib", "arm64-v8a")
    with zipfile.ZipFile(base_apk, "a", compression=zipfile.ZIP_STORED) as z:
        z.write(os.path.join(dexdir, "classes.dex"), "classes.dex")
        for name in ("rootfs.tar.gz", "rootfs.id"):
            z.write(os.path.join(APP, "assets", name), "assets/" + name)
        for name in ("tiny.tgz", "tiny.id"):
            z.write(os.path.join(tiny, name), "assets/" + name)
        z.write(guest_font.FONT, "assets/fonts/" + guest_font.NAME, compress_type=zipfile.ZIP_DEFLATED)
        z.write(guest_font.LICENSE, "assets/fonts/OFL.txt", compress_type=zipfile.ZIP_DEFLATED)
        z.write(os.path.join(ROOT, "rootfs-overlay", "opt", "alas-seed", "config", "alas.json"),
                "assets/alas.json")
        for name in ("libandroid-shmem.so", "libproot-loader.so", "libproot.so", "libtalloc.so"):
            z.write(os.path.join(libdir, name), "lib/arm64-v8a/" + name)
        for name in ("libtinydroid.so", "libframe.so"):
            z.write(os.path.join(tiny, name), "lib/arm64-v8a/" + name)
    print("apk with assets: %.1f MB" % (os.path.getsize(base_apk) / 1e6))

    # 6. zipalign
    aligned = os.path.join(OUT, "aligned.apk")
    if os.path.exists(aligned):
        os.remove(aligned)
    run([os.path.join(bt, "zipalign" + EXE), "-P", "16", "-f", "4", base_apk, aligned])

    # 7. keystore (a throw-away dev key, generated on the first build; keep it to allow in-place updates)
    keystore = os.path.join(OUT, "tinyalas.keystore")
    # Keep the local test key and its generated password outside version control.
    password_file = os.path.join(OUT, "signing.pass")
    if not os.path.exists(keystore):
        if not os.path.exists(password_file):
            with open(password_file, "x", encoding="ascii") as f:
                f.write(secrets.token_hex(24))
        run([keytool, "-genkeypair", "-keystore", keystore,
             "-storepass:file", password_file, "-alias", "tinyalas", "-keyalg", "RSA", "-keysize", "3072",
             "-validity", "20000", "-dname", "CN=tinyalas"])

    # 8. sign
    out_apk = os.path.join(DIST, APK_NAME)
    signed = os.path.join(OUT, "signed.apk")
    run([java, "-jar", os.path.join(bt, "lib", "apksigner.jar"), "sign",
         "--ks", keystore, "--ks-pass", "file:" + password_file,
         "--v1-signing-enabled", "false", "--v4-signing-enabled", "false",
         "--out", signed, aligned])
    run([java, "-jar", os.path.join(bt, "lib", "apksigner.jar"), "verify", signed])
    os.replace(signed, out_apk)
    print("BUILT", out_apk, "%.1f MB" % (os.path.getsize(out_apk) / 1e6))


if __name__ == "__main__":
    main()
