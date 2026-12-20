"""Bundle the exact SPAKE2 sources and application DEX for a signed APK."""

import argparse
import hashlib
from pathlib import Path
import subprocess
from zipfile import ZipFile, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent


def sources(archive, directory, prefix, commit):
    def git(*args):
        return subprocess.check_output(['git', '-C', directory, *args])
    if git('rev-parse', 'HEAD').decode().strip() != commit:
        raise ValueError(f'请核对源码版本：{directory}')
    for item in git('ls-files', '-z').decode().split('\0'):
        if item and (directory / item).is_file():
            archive.writestr(prefix + '/' + item, git('show', 'HEAD:' + item))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('apk', type=Path)
    parser.add_argument('source', type=Path)
    parser.add_argument('dex', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    with args.apk.open('rb') as apk:
        digest = hashlib.file_digest(apk, 'sha256').hexdigest()
    with ZipFile(args.apk) as apk:
        apk.getinfo('lib/arm64-v8a/libspake2.so')
        if b'com.github.MuntashirAkon.spake2-java:spake2-android:2.2.1' not in apk.read('assets/THIRD_PARTY_NOTICES.txt'):
            raise ValueError('SPAKE2 版本不匹配')
    if not (args.dex / 'classes.dex').is_file():
        raise ValueError('缺少不含 SPAKE2 的应用 DEX')
    with ZipFile(args.output, 'x', ZIP_DEFLATED) as archive:
        archive.writestr('apk.sha256', digest + '\n')
        for path in sorted(args.dex.glob('classes*.dex')):
            archive.write(path, 'dex/' + path.name)
        for name in ['relink.py', 'README.md']:
            archive.write(ROOT / name, name)
        archive.write(ROOT.parent / 'notices/licenses/GPL-3.0.txt', 'GPL-3.0.txt')
        sources(archive, args.source, 'spake2-java', '7615ddd680b990e14513ebb66eac4cb0dbf82464')
        sub = 'android/src/main/cpp/spake2-c'
        sources(archive, args.source / sub, 'spake2-java/' + sub, '0d15933e5ba3e662cb01245a7ac0dc9fca3eac31')


if __name__ == '__main__':
    main()
