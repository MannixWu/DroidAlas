#!/usr/bin/env python3
"""Fetches the prebuilt binaries DroidAlas reuses from two upstream releases.

  ecooxai/droidbox  v1.0.0   droidbox-noroot-android-arm64.apk
      -> app/assets/root.tgz    the guest Android 11 image (unpacked on first launch)
      -> app/assets/root.id     sha256(root.tgz); when it changes the app unpacks again
      -> app/lib/arm64-v8a/libdroidbox*.so   guest engine / GPU / venus libs

  Shinarin/ALAS-AOS v0.1.9   ALAS-AOS-v0.1.9-android-arm64.apk
      -> app/lib/arm64-v8a/libproot.so, libproot-loader.so, libtalloc.so, libandroid-shmem.so

Downloads are cached in .cache/ (git-ignored).  Nothing else is taken from those APKs.
"""
import hashlib
import os
import sys
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, ".cache")
APP = os.path.join(ROOT, "app")
ASSETS = os.path.join(APP, "assets")
LIB = os.path.join(APP, "lib", "arm64-v8a")

DROIDBOX = ("https://github.com/ecooxai/droidbox/releases/download/v1.0.0/droidbox-noroot-android-arm64.apk",
            ["lib/arm64-v8a/libdroidbox.so", "lib/arm64-v8a/libdroidbox-engine.so",
             "lib/arm64-v8a/libdroidbox-gpu.so", "lib/arm64-v8a/libdroidbox-venus.so"])
ALAS_AOS = ("https://github.com/Shinarin/ALAS-AOS/releases/download/v0.1.9/ALAS-AOS-v0.1.9-android-arm64.apk",
            ["lib/arm64-v8a/libproot.so", "lib/arm64-v8a/libproot-loader.so",
             "lib/arm64-v8a/libtalloc.so", "lib/arm64-v8a/libandroid-shmem.so"])


def download(url, dest):
    if os.path.isfile(dest) and os.path.getsize(dest) > 1_000_000:
        print("cached", os.path.basename(dest))
        return
    print("downloading", url)
    tmp = dest + ".part"
    with urllib.request.urlopen(url, timeout=120) as r, open(tmp, "wb") as f:
        while True:
            b = r.read(1 << 20)
            if not b:
                break
            f.write(b)
    os.replace(tmp, dest)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def main():
    os.makedirs(CACHE, exist_ok=True)
    os.makedirs(ASSETS, exist_ok=True)
    os.makedirs(LIB, exist_ok=True)

    for url, libs in (DROIDBOX, ALAS_AOS):
        apk = os.path.join(CACHE, url.rsplit("/", 1)[1])
        download(url, apk)
        with zipfile.ZipFile(apk) as z:
            for name in libs:
                target = os.path.join(LIB, os.path.basename(name))
                with z.open(name) as src, open(target, "wb") as dst:
                    dst.write(src.read())
                print("  extracted", os.path.basename(name))
            if url == DROIDBOX[0]:
                tgz = os.path.join(ASSETS, "root.tgz")
                with z.open("assets/root.tgz") as src, open(tgz, "wb") as dst:
                    while True:
                        b = src.read(1 << 20)
                        if not b:
                            break
                        dst.write(b)
                digest = sha256(tgz)
                with open(os.path.join(ASSETS, "root.id"), "w") as f:
                    f.write(digest + "\n")
                print("  extracted root.tgz ->", digest)
    print("done")


if __name__ == "__main__":
    sys.exit(main())
