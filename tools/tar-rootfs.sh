#!/bin/sh
# Repacks an ALAS rootfs source directory into the app's asset.
#
#   usage: tools/tar-rootfs.sh <rootfs-dir>        (run inside WSL / Linux; needs GNU tar)
#
# The directory is a Ubuntu 24.04 arm64 rootfs as proot sees it (/ = rootfs-dir), with
#   opt/alas            empty mount point  (ALAS itself is cloned on first launch)
#   opt/alas-ocr        OCR zerorpc server  (see rootfs-overlay/opt/alas-ocr)
#   opt/alas-run        gui_with_reload.py  (reload loop without multiprocessing.Event)
#   opt/alas-seed       seed config/alas.json + deploy.yaml, written on first launch
# Copy the overlay onto your rootfs first:
#   cp -a rootfs-overlay/opt/. <rootfs-dir>/opt/
#
# Afterwards copy the result to app/assets/rootfs.tar.gz and give app/assets/rootfs.id
# a new value: the app unpacks the rootfs again only when that id differs.
set -e
DIR=${1:?usage: tar-rootfs.sh <rootfs-dir>}
OUT=${2:-rootfs.tar.gz}
[ -d "$DIR/opt/alas-ocr" ] || echo "warning: $DIR/opt/alas-ocr missing" >&2
tar --format=gnu -czf "$OUT" -C "$DIR" .
ls -la "$OUT"
