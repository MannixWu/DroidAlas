#!/usr/bin/env python3
"""Builds the ALAS-Droidbox APK with aapt2 / javac / d8 / zipalign / apksigner (no gradle)."""
import glob
import os
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TC = os.path.join(ROOT, "work", "toolchain")
JAVA = os.path.join(TC, "jdk17", "jdk-17.0.21.1+2", "bin")
BT = os.path.join(TC, "sdk", "build-tools", "36.0.0")
JAR = os.path.join(TC, "sdk", "platforms", "android-36", "android.jar")
APP = os.path.join(ROOT, "work", "app")
OUT = os.path.join(ROOT, "work", "build")
DIST = os.path.join(ROOT, "outputs")
APK_NAME = "DroidAlas-0.6.6.apk"
KEYSTORE = os.path.join(OUT, "alas-droidbox.keystore")

def run(cmd, **kw):
    print(">", " ".join(str(c) for c in cmd)[:200])
    r = subprocess.run(cmd, **kw)
    if r.returncode != 0:
        sys.exit("failed: %s" % (cmd[0],))
    return r

def main():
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
    run([os.path.join(BT, "aapt2.exe"), "compile", "--dir", os.path.join(APP, "res"), "-o", res_zip])

    # 2. link manifest + resources + assets
    assets = os.path.join(APP, "assets")
    link = [os.path.join(BT, "aapt2.exe"), "link", "-I", JAR,
            "--manifest", os.path.join(APP, "AndroidManifest.xml"),
            "-A", assets, "-0", "gz", "-0", "tgz",
            "-o", base_apk, res_zip, "--java", gen,
            "--min-sdk-version", "30", "--target-sdk-version", "28",
            "--version-code", "41", "--version-name", "0.6.6"]
    if os.path.exists(base_apk):
        os.remove(base_apk)
    run(link)

    # 3. javac
    sources = sorted(glob.glob(os.path.join(APP, "src", "**", "*.java"), recursive=True))
    sources += sorted(glob.glob(os.path.join(gen, "**", "*.java"), recursive=True))
    run([os.path.join(JAVA, "javac.exe"), "-Xlint:-options", "-encoding", "UTF-8", "--release", "17",
         "-cp", JAR, "-d", classes] + sources)

    # 4. d8
    class_files = sorted(glob.glob(os.path.join(classes, "**", "*.class"), recursive=True))
    run([os.path.join(JAVA, "java.exe"), "-Xmx2g", "-cp", os.path.join(BT, "lib", "d8.jar"),
         "com.android.tools.r8.D8", "--release", "--min-api", "30", "--lib", JAR,
         "--output", dexdir] + class_files)

    # 5. add classes.dex + lib/ into the apk (stored, like droidbox does)
    libdir = os.path.join(APP, "lib", "arm64-v8a")
    with zipfile.ZipFile(base_apk, "a", compression=zipfile.ZIP_STORED) as z:
        names = set(z.namelist())
        for entry, src in [("classes.dex", os.path.join(dexdir, "classes.dex"))]:
            if entry in names: z.writestr(entry, open(src, "rb").read()); continue
            z.write(src, entry)
        for so in sorted(glob.glob(os.path.join(libdir, "*.so"))):
            entry = "lib/arm64-v8a/" + os.path.basename(so)
            if entry in names: continue
            z.write(so, entry)
    print("apk with assets: %.1f MB" % (os.path.getsize(base_apk) / 1e6))

    # 6. zipalign
    aligned = os.path.join(OUT, "aligned.apk")
    if os.path.exists(aligned): os.remove(aligned)
    run([os.path.join(BT, "zipalign.exe"), "-p", "-f", "4", base_apk, aligned])

    # 7. keystore
    if not os.path.exists(KEYSTORE):
        run([os.path.join(JAVA, "keytool.exe"), "-genkeypair", "-keystore", KEYSTORE,
             "-storepass", "droidbox", "-alias", "droidbox", "-keyalg", "RSA", "-keysize", "3072",
             "-validity", "20000", "-dname", "CN=alas-droidbox"])

    # 8. sign
    out_apk = os.path.join(DIST, APK_NAME)
    if os.path.exists(out_apk): os.remove(out_apk)
    run([os.path.join(JAVA, "java.exe"), "-jar", os.path.join(BT, "lib", "apksigner.jar"), "sign",
         "--ks", KEYSTORE, "--ks-pass", "pass:droidbox", "--key-pass", "pass:droidbox",
         "--v1-signing-enabled", "false", "--v4-signing-enabled", "false",
         "--out", out_apk, aligned])
    print("BUILT", out_apk, "%.1f MB" % (os.path.getsize(out_apk) / 1e6))

if __name__ == "__main__":
    main()
