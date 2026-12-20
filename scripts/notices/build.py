"""Generate one offline notice file per application distribution."""

import argparse
from collections import defaultdict
import json
from pathlib import Path
import re
import sys

from rust import collect_rust
from platforms import collect_platform

ROOT = Path(__file__).resolve().parents[3]
FILE = 'THIRD_PARTY_NOTICES.txt'
DOCUMENT = re.compile(r'^(?:licen[cs]es?|notice|copyright|copying|ofl|third[-_]party[-_]notices)(?:[._-].*)?$', re.I)
LICENSES = Path(__file__).parent / 'licenses'


class Notices:
    def __init__(self):
        self.by_text = defaultdict(set)
        self.missing = set()
        self.apache = (ROOT / 'apps/LICENSE').read_text()
        self.supplements = defaultdict(set)
        for spec in json.loads((LICENSES / 'sources.json').read_text()).values():
            text = (LICENSES / spec['file']).read_text().strip()
            if not text:
                raise ValueError(spec['file'])
            for name in spec['packages']:
                self.supplements[name].add(text)

    @staticmethod
    def files(root):
        for path in root.iterdir():
            if path.is_file() and DOCUMENT.match(path.name):
                yield path
            elif path.is_dir() and path.name.lower() in ('licenses', 'licences'):
                yield from (p for p in path.rglob('*') if p.is_file())

    def add(self, name, documents, license_id=None, *, source=None):
        texts = {text.replace('\r\n', '\n').strip() for text in documents if text.strip()}
        key = name.replace(' ', '-')
        texts.update(self.supplements.get(key, ()))
        if key == 'freetype':
            texts.add('Portions of this software are copyright © 2020 The FreeType Project '
                      '(www.freetype.org). All rights reserved.')
        if key.startswith('com.github.MuntashirAkon.spake2-java:'):
            texts.update(self.supplements['GPL-3.0'])
            texts.add('SPAKE2-Java\nCopyright 2021 Muntashir Al-Islam\nLGPL-3.0\n'
                      'https://github.com/MuntashirAkon/spake2-java')
        if key == 'com.github.MuntashirAkon:libadb-android:3.1.1':
            texts.add(self.apache.strip())
        # 仅对明确声明 Apache-2.0 或可任选该协议的包提供同一份标准文本。
        if license_id in ('Apache-2.0', 'Apache-2.0 OR MIT', 'MIT OR Apache-2.0',
                          'Apache-2.0/MIT', 'MIT/Apache-2.0', 'Zlib OR Apache-2.0 OR MIT'):
            if not any('Apache License' in text for text in texts):
                texts.add(self.apache.strip())
        if not texts:
            self.missing.add(name + (' (' + license_id + ')' if license_id else ''))
        if source:
            name += ' — ' + source
        for text in texts:
            self.by_text[text].add(name)

    def format(self):
        # 相同原文只保留一份，原有版权行不同的文本不合并。
        groups = sorted((sorted(names), text) for text, names in self.by_text.items())
        return '\n\n\n'.join('\n'.join(names) + '\n' + '=' * 40 + '\n\n' + text
                            for names, text in groups)


def merge_web_notices(notices, web):
    manifest = Path(str(web.resolve()) + '.licenses.json')
    data = json.loads(manifest.read_text(encoding='utf-8'))
    if data['version'] != 1 or not data['groups']:
        raise ValueError('Web 许可清单无效，请重新构建 Web')
    for group in data['groups']:
        text = group['text']
        names = group['names']
        if not isinstance(text, str) or not text.strip() or not names or not all(
                isinstance(name, str) and name.strip() for name in names):
            raise ValueError('Web 许可清单缺少包名或许可原文')
        # 只按完整文本去重；不把版权行不同的许可证归为同一段。
        notices.by_text[text.replace('\r\n', '\n').strip()].update(names)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('platform', choices=['ios', 'desktop', 'play', 'full'])
    parser.add_argument('web', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--android-artifacts', type=Path)
    parser.add_argument('--vnc', action='store_true')
    args = parser.parse_args()
    notices = Notices()
    codex = ROOT / 'agent-core/codex'
    merge_web_notices(notices, args.web)
    notices.add('OpenAI Codex', [(codex / 'NOTICE').read_text(encoding='utf-8'),
                                (codex / 'LICENSE').read_text(encoding='utf-8')])
    collect_rust(ROOT, args.platform, notices, args.vnc)
    collect_platform(ROOT / 'apps', args, notices, DOCUMENT)
    if notices.missing:
        print(f'{len(notices.missing)} 项缺少许可原文，需核对：', file=sys.stderr)
        print('\n'.join(sorted(notices.missing)), file=sys.stderr)
        sys.exit(1)
    output = args.output / FILE
    output.parent.mkdir(exist_ok=True, parents=True)
    output.write_text(notices.format() + '\n', encoding='utf-8')


if __name__ == '__main__':
    main()
