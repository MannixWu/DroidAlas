"""Download verified ALAS userspace and the guest's Simplified Chinese font."""
import hashlib
from pathlib import Path
import shutil
import tempfile
import urllib.request

import guest_font

URL = 'https://github.com/MannixWu/DroidAlas/releases/download/v0.6.3/rootfs.tar.gz'
SHA256 = 'f0680754f635379b35a307d328d57b8173e5a8768444a106bdb5e6bb5d8a85e9'
DEST = Path(__file__).resolve().parents[1] / 'app/assets/rootfs.tar.gz'


def check(path):
    with path.open('rb') as f:
        if hashlib.file_digest(f, 'sha256').hexdigest() != SHA256:
            raise ValueError(f'{path} differs from v0.6.3; check the file before replacing it')


if __name__ == '__main__':
    if DEST.exists():
        check(DEST)
    else:
        with tempfile.TemporaryDirectory(dir=DEST.parent) as folder:
            temp = Path(folder) / 'rootfs.tar.gz'
            with urllib.request.urlopen(URL, timeout=120) as response, temp.open('wb') as f:
                shutil.copyfileobj(response, f, 1 << 20)
            check(temp)
            temp.replace(DEST)
    print('Verified ALAS rootfs', SHA256)
    guest_font.fetch()
