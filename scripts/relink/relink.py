"""Recombine the distributed Android application with a replacement SPAKE2 AAR."""

import argparse
from copy import copy
import hashlib
from pathlib import Path
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_STORED

ROOT = Path(__file__).resolve().parent
LIB = 'lib/arm64-v8a/libspake2.so'
DEX = re.compile(r'classes\d*\.dex')
SIGNATURE = re.compile(r'META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC))', re.I)


def main():
    parser = argparse.ArgumentParser(description='用替换后的 SPAKE2 库重新组合 Eyo Android Full')
    parser.add_argument('apk', type=Path)
    parser.add_argument('aar', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    if args.output.exists():
        parser.error('请指定新的输出路径')
    with args.apk.open('rb') as apk:
        if hashlib.file_digest(apk, 'sha256').hexdigest() != (ROOT / 'apk.sha256').read_text().strip():
            parser.error('需要与本材料对应的原始 APK')
    with TemporaryDirectory() as directory:
        work = Path(directory)
        with ZipFile(args.aar) as aar:
            jar = aar.extract('classes.jar', work)
            so = aar.read('jni/arm64-v8a/libspake2.so')
        subprocess.run(['d8', '--release', '--min-api', '26', '--output', work, jar], check=True)
        dex = sorted((ROOT / 'dex').glob('classes*.dex')) + sorted(work.glob('classes*.dex'))
        if not (work / 'classes.dex').is_file() or not (ROOT / 'dex/classes.dex').is_file():
            raise ValueError('缺少应用或库的 DEX')
        raw = work / 'unsigned.apk'
        with ZipFile(args.apk) as source, ZipFile(raw, 'x') as out:
            source.getinfo(LIB)
            for entry in source.infolist():
                name = entry.filename
                if name == LIB or DEX.fullmatch(name) or SIGNATURE.fullmatch(name):
                    continue
                with source.open(entry) as src, out.open(copy(entry), 'w') as dst:
                    shutil.copyfileobj(src, dst)
            for n, path in enumerate(dex, start=1):
                out.write(path, 'classes.dex' if n == 1 else f'classes{n}.dex', ZIP_STORED)
            out.writestr(LIB, so, ZIP_STORED)
        subprocess.run(['zipalign', '-P', '16', '4', raw, args.output], check=True)


if __name__ == '__main__':
    main()
