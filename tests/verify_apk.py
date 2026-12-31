"""Verify the signed APK's contents against the staged TinyDroid input."""
import hashlib
import json
from pathlib import Path
import sys
import tarfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))
from prepare_tiny import check_host, REQUIRED  # noqa: E402


def verify(apk):
    with zipfile.ZipFile(apk) as z:
        entries = z.namelist()
        assert len(entries) == len(set(entries))
        assert not any('droidbox' in name or name in {'assets/root.tgz', 'assets/root.id'} for name in entries)
        assert z.testzip() is None
        dex = z.read('classes.dex')
        font = 'fonts/NotoSansSC-Regular.otf'
        font_hash = 'faa6c9df652116dde789d351359f3d7e5d2285a2b2a1f04a2d7244df706d5ea9'
        assert hashlib.sha256(z.read('assets/' + font)).hexdigest() == font_hash
        assert b'SIL OPEN FONT LICENSE Version 1.1' in z.read('assets/fonts/OFL.txt')
        assert b'NotoSansSC-Regular.otf' in dex and b'.fonts' in dex
        assert all(name in dex for name in (b'availablePort', b'syncGuestSerial', b'monitorAdb', b'hasFrame'))
        assert b'com/tinydroid/alas/AlasActivity;' in dex and b'com/droidbox/app' not in dex
        lib = 'lib/arm64-v8a/'
        host = z.read(lib + 'libtinydroid.so')
        assert b'NotoSansSC-Regular.otf' in host and b'.fonts' in host
        check_host(host)
        assert host == (ROOT / 'build/tiny/libtinydroid.so').read_bytes()
        assert b'Java_com_tinydroid_alas_FrameView_unpack' in z.read(lib + 'libframe.so')
        for name in ['libproot.so', 'libproot-loader.so', 'libandroid-shmem.so', 'libtalloc.so']:
            assert z.read(lib + name) == (ROOT / 'app' / lib / name).read_bytes()
        assert len(z.read('assets/tiny.id')) == 64
        with z.open('assets/tiny.tgz') as raw, tarfile.open(fileobj=raw, mode='r|gz') as tar:
            members = list(tar)
        assert REQUIRED | {'LICENSE', 'NOTICE'} <= {m.name for m in members if m.isfile() and m.size}
        assert sum(m.issym() for m in members) == 6
        assert all(m.name.startswith('image/') or m.name in {'LICENSE', 'NOTICE', 'NOTICE-runtime'} for m in members)
        with z.open('assets/rootfs.tar.gz') as raw:
            assert hashlib.file_digest(raw, 'sha256').hexdigest() == 'f0680754f635379b35a307d328d57b8173e5a8768444a106bdb5e6bb5d8a85e9'
        config = json.loads(z.read('assets/alas.json'))['Alas']['Emulator']
        assert config['Serial'] == '127.0.0.1:5566'
        assert config['ControlMethod'] == config['ScreenshotMethod'] == 'ADB'
        print('APK contents OK, host SHA-256', hashlib.sha256(host).hexdigest())
    with apk.open('rb') as f:
        print(apk.stat().st_size, 'bytes, APK SHA-256', hashlib.file_digest(f, 'sha256').hexdigest())


if __name__ == '__main__':
    verify(ROOT / 'outputs/TinyAlas-0.6.3.apk')
