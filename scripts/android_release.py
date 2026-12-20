"""Build the Android arm64 Full distribution from the sibling workspaces."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / 'apps/android-app'
RENDER = ROOT / 'render-pipeline'
HOST = ROOT / 'agent-core/codex/codex-rs'
OUTPUT = ANDROID / 'app/build/outputs/apk/full/release'
UNSIGNED = OUTPUT / 'app-full-release-unsigned.apk'


def release_env():
    env = os.environ.copy()
    # 标准化开发机目录，包括 Cargo 的注册表、工作树和外置卷临时目录。
    paths = {Path.home(): '/build', ROOT.parent: '/src'}
    if ROOT.parts[1] == 'Volumes':
        paths.pop(ROOT.parent)
        paths[Path(*ROOT.parts[:3])] = '/src'
    if 'TMPDIR' in env:
        temp = Path(env['TMPDIR']).resolve()
        if not any(temp.is_relative_to(path) for path in paths):
            paths[temp] = '/tmp'
    flags = [f'{src}={dest}' for src, dest in paths.items()]
    if 'RUSTFLAGS' in env or 'CARGO_ENCODED_RUSTFLAGS' in env:
        raise ValueError('请移除会覆盖目标路径映射的全局 Rust 编译参数')
    for key, prefix in [('CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS', '--remap-path-prefix'),
                        ('CFLAGS_aarch64_linux_android', '-ffile-prefix-map'),
                        ('CXXFLAGS_aarch64_linux_android', '-ffile-prefix-map')]:
        env[key] = ' '.join([env.get(key, ''), *(f'{prefix}={flag}' for flag in flags)]).strip()
    env['EYO_BUILD_FEATURES'] = ''
    # 让 openssl-sys 识别与开发构建不同的输入，避免复用包含本机路径的静态库。
    env['AARCH64_LINUX_ANDROID_OPENSSL_NO_VENDOR'] = '0'
    env['MAKEFILES'] = str(Path(__file__).with_name('android-openssl.mk').resolve())
    return env


def native(run, host_libs):
    run(HOST, 'cargo', 'ndk', '--link-builtins', '-t', 'arm64-v8a', '-o', host_libs,
        'build', '--locked', '--lib', '-p', 'infinity-app-host',
        '--features', 'native-code-mode,plugin-host-v8', '--release')
    run(ROOT / 'browser-driver/browser-driver-rs', 'just', 'android-release')
    run(ROOT / 'git-explorer/rs', 'just', 'android-so')
    run(RENDER / 'rs', 'just', 'build-pointer-gestures-android')
    run(RENDER, 'python3', 'waypipe-client/build_android.py')
    gui = RENDER / 'android/gui-bridge/src/main/jniLibs'
    run(RENDER / 'rs', 'cargo', 'ndk', '-t', 'arm64-v8a', '-o', gui,
        'build', '--locked', '--release', '-p', 'wayland-bridge',
        LIBRARY_PATH=str(gui / 'arm64-v8a'))


def verify_paths(apk):
    # 扫描解压后的文件内容；跨缓冲区的路径也必须检出，日志不输出匹配内容。
    prefixes = [os.fsencode(str(path) + '/') for path in (Path.home(), ROOT, Path(os.environ['ANDROID_NDK_HOME']))]
    overlap = max(map(len, prefixes)) - 1
    with ZipFile(apk) as archive:
        for item in archive.infolist():
            with archive.open(item) as stream:
                tail = b''
                while chunk := stream.read(1024 * 1024):
                    data = tail + chunk
                    if any(prefix in data for prefix in prefixes):
                        raise ValueError(f'发布内容仍含开发机路径：{item.filename}')
                    tail = data[-overlap:]


def sign_apk(run, keystore, alias):
    signed = OUTPUT / 'Eyo-arm64-v8a.apk'
    run(OUTPUT, 'zipalign', '-c', '-P', '16', '4', UNSIGNED)
    run(OUTPUT, 'apksigner', 'sign', '--ks', keystore.resolve(),
        '--ks-key-alias', alias, '--ks-pass', 'stdin', '--out', signed, UNSIGNED, stdin=None)
    run(OUTPUT, 'apksigner', 'verify', '--verbose', '--print-certs', signed)


def main():
    parser = argparse.ArgumentParser(description='构建 Eyo Android Full arm64 Release APK')
    parser.add_argument('--runtime-bundle', required=True, type=Path)
    parser.add_argument('--godot-player', required=True, type=Path)
    parser.add_argument('--v8', required=True, type=Path, help='Android arm64 sandbox V8 产物目录')
    parser.add_argument('--work', type=Path, default=ANDROID / 'build/eyo-release')
    parser.add_argument('--version-code', required=True, type=int)
    parser.add_argument('--version-name', required=True)
    parser.add_argument('--gradle-offline', action='store_true')
    parser.add_argument('--keystore', type=Path, help='仓库外的发布密钥库，密码由 apksigner 从标准输入读取')
    parser.add_argument('--key-alias')
    parser.add_argument('--relink-source', type=Path, help='SPAKE2-Java 2.2.1 含子模块的源码检出目录')
    args = parser.parse_args()
    if args.version_code < 1 or not args.version_name.strip():
        parser.error('请设置正整数版本号和非空版本名')
    if bool(args.keystore) != bool(args.key_alias):
        parser.error('--keystore 与 --key-alias 必须同时提供')
    if args.relink_source and not args.keystore:
        parser.error('重新组合材料必须对应签名后的 APK')
    if args.keystore and (not args.keystore.is_file() or args.keystore.resolve().is_relative_to(ROOT)):
        parser.error('请指定仓库外已存在的签名文件')
    env = release_env()
    runtime = args.runtime_bundle.resolve()
    v8 = args.v8.resolve()
    env['RUSTY_V8_ARCHIVE'] = str(v8 / 'librusty_v8.a')
    env['RUSTY_V8_SRC_BINDING_PATH'] = str(v8 / 'src_binding.rs')
    for path in [args.godot_player, runtime / 'assets/rivetoo-runtime/runtime-bundle.json', v8 / 'librusty_v8.a',
                 v8 / 'src_binding.rs', RENDER / 'android/gui-bridge/src/main/jniLibs/arm64-v8a/libxkbcommon.so']:
        if not path.is_file():
            parser.error(f'缺少发布输入：{path}')

    def run(directory, *cmd, stdin=subprocess.DEVNULL, **extra):
        # 只有签名命令能读取签名密码，构建工具不继承输入流。
        subprocess.run(cmd, check=True, cwd=directory, env={**env, **extra}, stdin=stdin)

    web = args.work.resolve() / 'web'
    host = args.work.resolve() / 'host'
    native(run, host)
    run(ROOT / 'web-ui', 'npm', 'run', 'build:local-app', '-w', '@ririv/app-ui', '--',
        '--outDir', web, '--emptyOutDir')
    gradle = ['./gradlew', *(['--offline'] if args.gradle_offline else []),
        '-PbrowserDriverAbis=arm64-v8a', f'-PandroidRuntimeBundleDir={runtime}',
        f'-Pinfinity.godotPlayerLibrary={args.godot_player.resolve()}',
        f'-Pinfinity.webUiDistDir={web}', f'-Peyo.fullHostJniDir={host}',
        f'-Peyo.versionCode={args.version_code}', f'-Peyo.versionName={args.version_name}']
    relink = Path(__file__).resolve().parent / 'relink'
    with TemporaryDirectory(dir=args.work) as staging:
        dex = Path(staging) / 'dex'
        if args.relink_source:
            run(ANDROID, *gradle, '--init-script', relink / 'without-spake2.gradle', ':app:mergeDexFullRelease')
            shutil.copytree(ANDROID / 'app/build/intermediates/dex/fullRelease/mergeDexFullRelease', dex)
        run(ANDROID, *gradle, ':validateAndroidRuntimeBundle',
            ':app:verifyDistributionBoundaries', ':app:verifyFullReleaseApkBoundary')
        verify_paths(UNSIGNED)
        if args.keystore:
            sign_apk(run, args.keystore, args.key_alias)
        if args.relink_source:
            run(OUTPUT, sys.executable, relink / 'package.py', 'Eyo-arm64-v8a.apk',
                args.relink_source.resolve(), dex, 'Eyo-SPAKE2.zip')


if __name__ == '__main__':
    main()
