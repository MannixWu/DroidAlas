"""Stage the local ReDawnDroid Android executable and the portable v0.11.5 image."""
import argparse
import hashlib
import io
from pathlib import Path
import posixpath
import struct
import tarfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
RUNTIME_SHA = 'ea4dda0ab312f455ba64d6c276074c3736fa8a7643086c8d2b88c5ec30207730'
REQUIRED = {'image/system/framework/tinydroid.dex', 'image/system/app/home.apk',
            'image/apex/com.android.i18n/etc/icu/translit66l.dat', 'image/NOTICE.txt', 'NOTICE-runtime'}


def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def check_host(data):
    if data[:6] != b'\x7fELF\x02\x01' or data[16:20] != b'\x03\0\xb7\0':
        raise ValueError('expected an arm64 PIE executable')
    phoff, = struct.unpack_from('<Q', data, 32)
    size, count = struct.unpack_from('<HH', data, 54)
    for i in range(count):
        kind, _, off, _, _, length = struct.unpack_from('<IIQQQQ', data, phoff + i*size)
        if kind == 3 and data[off:off+length] == b'/system/bin/linker64\0':
            break
    else:
        raise ValueError('expected Android linker64, not a Linux or Windows host')
    if not all(flag in data for flag in (b'--framebus', b'--azl-fps', b'--no-login-scan', b'INP1', b'FB02')):
        raise ValueError('expected a ReDawnDroid build with FrameBus')


def prepare(source, binary, runtime):
    out = ROOT / 'build/tiny'
    out.mkdir(parents=True, exist_ok=True)
    host = binary.read_bytes()
    check_host(host)
    if digest(runtime) != RUNTIME_SHA:
        raise ValueError('unexpected upstream runtime SHA-256')
    files, links = {}, {}
    with tarfile.open(runtime, 'r|xz') as archive:
        for entry in archive:
            name = entry.name.partition('/')[2]
            if name == 'NOTICE':
                name = 'NOTICE-runtime'
            elif not name.startswith('image/') or entry.isdir():
                continue
            if name != posixpath.normpath(name) or '\\' in name or name in files or name in links:
                raise ValueError(name)
            if entry.issym():
                links[name] = entry.linkname
            elif entry.isfile():
                files[name] = archive.extractfile(entry).read()
            else:
                raise ValueError(name)
    if not REQUIRED <= files.keys() or len(links) != 6:
        raise ValueError('incomplete Android image')
    for name, target in links.items():
        if posixpath.normpath(posixpath.join(posixpath.dirname(name), target)) not in files or target.startswith('/'):
            raise ValueError(name)
    for name in ('LICENSE', 'NOTICE'):
        files[name] = (source / name).read_bytes()
    image = out / 'tiny.tgz'
    with tarfile.open(image, 'w:gz', format=tarfile.GNU_FORMAT, compresslevel=5) as target:
        for name, data in sorted(files.items()):
            info = tarfile.TarInfo(name)
            info.size = len(data)
            info.mode = 0o755 if '/bin/' in name else 0o644
            target.addfile(info, io.BytesIO(data))
        for name, link in sorted(links.items()):
            info = tarfile.TarInfo(name)
            info.type, info.linkname = tarfile.SYMTYPE, link
            target.addfile(info)
    # Stable across rebuilds even though gzip writes the current timestamp.
    h = hashlib.sha256(bytes.fromhex(RUNTIME_SHA))
    for name in ('LICENSE', 'NOTICE'):
        h.update(files[name])
    (out / 'tiny.id').write_text(h.hexdigest(), encoding='ascii')
    (out / 'libtinydroid.so').write_bytes(host)
    print('TinyDroid', hashlib.sha256(host).hexdigest(), len(files), 'files,', len(links), 'links')


def reuse(apk):
    """Recover the exact runtime inputs from the published Android test build."""
    out = ROOT / 'build/tiny'
    out.mkdir(parents=True, exist_ok=True)
    expected = {
        'lib/arm64-v8a/libtinydroid.so': '559291d45803c791907330a00dcfe64774ff3edee3b913acd457fc8ceb15659e',
        'assets/tiny.tgz': 'a814a4992ff25cf1656ce75b8ed8359003025301ca91ba34b1f59b796ae8cc51',
        'assets/tiny.id': '00246e44e44970939fa12d0b8bb87dbcc91d281e4230555fa54cb6909c40b712',
    }
    with zipfile.ZipFile(apk) as z:
        for name, checksum in expected.items():
            info = z.getinfo(name)
            if info.file_size > 64 << 20:
                raise ValueError(name)
            data = z.read(info)
            if hashlib.sha256(data).hexdigest() != checksum:
                raise ValueError('unexpected release component: ' + name)
            (out / Path(name).name).write_bytes(data)
    print('Verified the Android host, image and version from the test APK')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, default=ROOT.parent / 'tinydroid')
    parser.add_argument('--binary', type=Path)
    parser.add_argument('--runtime', type=Path)
    parser.add_argument('--from-apk', type=Path)
    args = parser.parse_args()
    if args.from_apk and not (args.binary or args.runtime):
        reuse(args.from_apk)
    elif args.binary and args.runtime and not args.from_apk:
        prepare(args.source, args.binary, args.runtime)
    else:
        parser.error('specify --from-apk or both --binary and --runtime')
