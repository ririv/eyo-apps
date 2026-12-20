"""Collect the target's normal Cargo dependency graph without build tools."""

import json
from pathlib import Path
import re
import subprocess


def collect(directory, target, packages, features, notices):
    def cargo(*args):
        return subprocess.check_output(['cargo', *args, '--locked'], cwd=directory, text=True)

    flags = ['--features', features] if features else []
    tree = cargo('tree', '--target', target, '--edges', 'normal,no-proc-macro',
                 '--prefix', 'none', '--format', '{p}', *flags,
                 *(arg for pkg in packages for arg in ('-p', pkg)))
    selected = set(re.findall(r'^([^ ]+) v([^ \n]+)', tree, re.MULTILINE))
    metadata = json.loads(cargo('metadata', '--format-version', '1', '--filter-platform', target))
    for pkg in metadata['packages']:
        if not pkg['source'] or (pkg['name'], pkg['version']) not in selected:
            continue
        root = Path(pkg['manifest_path']).parent
        files = set(notices.files(root))
        if pkg['license_file']:
            files.add(root / pkg['license_file'])
        label = f"{pkg['name']} {pkg['version']}"
        source = None
        if not files and pkg['license'] == 'MIT':
            source = ' · '.join(filter(None, [pkg['repository'], *(
                author.split('<')[0].strip() for author in pkg['authors'])]))
        if pkg['license'] == 'MPL-2.0' and pkg['source'].startswith('registry+'):
            source = f"https://crates.io/api/v1/crates/{pkg['name']}/{pkg['version']}/download"
        notices.add(label, [p.read_text() for p in sorted(files)], pkg['license'], source=source)


def collect_rust(root, platform, notices, vnc):
    host = root / 'agent-core/codex/codex-rs'
    if platform == 'desktop':
        target = next(line.split(': ')[1] for line in subprocess.check_output(
            ['rustc', '-vV'], text=True).splitlines() if line.startswith('host:'))
        collect(host, target, ['infinity-app-host'], 'desktop', notices)
        collect(host, target, ['codex-code-mode-host'], '', notices)
        return
    apple = platform == 'ios'
    target = 'aarch64-apple-ios' if apple else 'aarch64-linux-android'
    features = {'ios': 'webview-code-mode', 'full': 'native-code-mode,plugin-host-v8',
                'play': 'native-code-mode'}
    collect(host, target, ['infinity-app-host'], features[platform], notices)
    collect(root / 'browser-driver/browser-driver-rs', target, ['browser-driver'], 'cdp,virtual_display', notices)
    collect(root / 'dictionary-reader/host', target, ['dictionary-host'], '', notices)
    if vnc:
        package = 'infinity-apple-screen-sharing-ffi' if apple else 'infinity-vnc-client'
        collect(root / 'render-pipeline/rs', target, [package], '', notices)
    if not apple:
        collect(root / 'git-explorer/rs', target, ['bridge'], '', notices)
        collect(root / 'render-pipeline/rs', target, ['wayland-bridge', 'pointer-gestures'], '', notices)
