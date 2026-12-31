"""Pin the unmodified Noto Sans SC Regular face used by the guest."""
import hashlib
from pathlib import Path
import shutil
import tempfile
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
NAME = 'NotoSansSC-Regular.otf'
FONT = ROOT / 'build/fonts' / NAME
LICENSE = ROOT / 'docs/NotoSansSC-OFL.txt'
REVISION = 'f8d157532fbfaeda587e826d4cd5b21a49186f7c'
URL = f'https://raw.githubusercontent.com/notofonts/noto-cjk/{REVISION}/Sans/SubsetOTF/SC/{NAME}'
SHA256 = 'faa6c9df652116dde789d351359f3d7e5d2285a2b2a1f04a2d7244df706d5ea9'


def verify(path=FONT):
    with path.open('rb') as f:
        if hashlib.file_digest(f, 'sha256').hexdigest() != SHA256:
            raise ValueError(f'Unexpected Noto Sans SC font: {path}')


def fetch():
    FONT.parent.mkdir(parents=True, exist_ok=True)
    if not FONT.exists():
        with tempfile.TemporaryDirectory(dir=FONT.parent) as folder:
            temp = Path(folder) / NAME
            with urllib.request.urlopen(URL, timeout=120) as response, temp.open('wb') as out:
                shutil.copyfileobj(response, out)
            verify(temp)
            temp.replace(FONT)
    verify()
    print('Verified Noto Sans SC', SHA256)
