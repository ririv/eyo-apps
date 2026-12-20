"""Extract bundled notices from runtime archives, without unpacking them to disk."""

from io import BytesIO
import json
import re
from pathlib import Path
import zipfile
from xml.etree import ElementTree


def pom_licenses(directory, seen):
    if directory in seen:
        return
    seen.add(directory)
    for path in directory.glob('*/*.pom'):
        pom = ElementTree.parse(path)
        licenses = pom.findall('./{*}licenses/{*}license')
        if licenses:
            for license in licenses:
                yield license.findtext('{*}url')
            continue
        # 仅沿 Gradle 本机缓存中可确定的父坐标读取继承的声明。
        parent = pom.find('./{*}parent')
        if parent is not None:
            parts = [parent.findtext('{*}' + k) for k in ('groupId', 'artifactId', 'version')]
            if all(p and re.fullmatch(r'[\w-][\w.+-]*', p) for p in parts):
                yield from pom_licenses(directory.parents[2].joinpath(*parts), seen)


def maven_license(artifact):
    pom_urls = set(pom_licenses(artifact.parent.parent, set()))
    if pom_urls and all(url and url.rstrip('/').removesuffix('.txt') in (
            'https://www.apache.org/licenses/LICENSE-2.0', 'http://www.apache.org/licenses/LICENSE-2.0')
            for url in pom_urls):
        return 'Apache-2.0'
    return None


def archive_texts(archive, pattern):
    with zipfile.ZipFile(archive) as package:
        for name in sorted(package.namelist()):
            if name.endswith(('/', '.class')):
                continue
            if name == 'classes.jar' or (name.startswith('libs/') and name.endswith('.jar')):
                yield from archive_texts(BytesIO(package.read(name)), pattern)
            elif pattern.match(Path(name).name) or '/licenses/' in name.lower():
                yield package.read(name).decode('utf-8')


def apple(app, notices, pattern, vnc):
    python = app / 'EmbeddedPython'
    notices.add('CPython', [p.read_text() for p in (python / 'Python.xcframework/lib').glob('python*/LICENSE.txt')])
    for row in (python / 'wheels.lock').read_text().splitlines():
        platform, _, source = row.split()
        if platform != 'iphoneos':
            continue
        wheel = (app / 'build/python-wheels/iphoneos' / Path(source).name
                 if source.startswith('https://') else python / source)
        notices.add(wheel.name, archive_texts(wheel, pattern))
    artifacts = app / 'EmbeddedCommands/Artifacts'
    for name in ('ios_system', 'dash'):
        notices.add(name, [(artifacts / (name + '-LICENSE.txt')).read_text()])
    if vnc:
        notices.add('zdesk', [(app / 'apple-app/RemoteDesktop/Licenses/zdesk.txt').read_text()])
    for name in ('libssh2', 'openssl', 'curl_ios', 'network_ios', 'bc_ios'):
        notices.add(name, [p.read_text() for p in notices.files(artifacts / (name + '.xcframework'))])
    for package in sorted((artifacts / 'iphoneos').glob('*.xcframework')):
        notices.add(package.stem, [p.read_text() for p in notices.files(package)])


def desktop(app, notices):
    lock = json.loads((app / 'package-lock.json').read_text())
    for path, pkg in lock['packages'].items():
        if not path or (pkg.get('dev') and path != 'node_modules/electron'):
            continue
        notices.add(path.split('node_modules/')[-1] + ' ' + pkg['version'],
                    [p.read_text() for p in notices.files(app / path)], pkg.get('license'))


def collect_platform(apps, args, notices, pattern):
    if args.platform == 'ios':
        return apple(apps / 'apple-app', notices, pattern, args.vnc)
    if args.platform == 'desktop':
        return desktop(apps / 'desktop-app', notices)
    for line in args.android_artifacts.read_text().splitlines():
        name, path = line.split('\t')
        notices.add(name, archive_texts(path, pattern), maven_license(Path(path)))
    if args.platform == 'full':
        import tomllib
        bundle = tomllib.loads((apps / 'android-app/runtime-bundle.toml').read_text())
        for component in bundle['components']:
            if component['name'] == 'nodejs':
                notices.add('nodejs ' + component['version'], [])
        assets = apps / 'android-app/godot-player/build/generated/assets/godot-web'
        notices.add('Godot', [p.read_text() for p in assets.glob('godot-*.txt')])
