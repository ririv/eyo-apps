#!/usr/bin/env python3

from __future__ import annotations

import argparse
import binascii
import shutil
import subprocess
import tarfile
import tempfile
from dataclasses import dataclass
from pathlib import Path

from bundle_expander import (
    LoadedArchive,
    _extract_tar_to_dir,
    _load_archives,
    _materialize_runtime_tree,
    _require_archive,
    _resolve_install_order,
)


@dataclass(frozen=True, slots=True)
class SeparateRuntimeAssetSpec:
    package_name: str
    asset_path: Path


def _parse_separate_runtime_asset(value: str) -> SeparateRuntimeAssetSpec:
    if "=" not in value:
        raise argparse.ArgumentTypeError(
            "独立 runtime 资产参数必须是 <package>=<asset_path>",
        )
    package_name, asset_path = value.split("=", 1)
    package_name = package_name.strip()
    asset_path = asset_path.strip()
    if not package_name:
        raise argparse.ArgumentTypeError("独立 runtime 资产缺少 package 名")
    if not asset_path:
        raise argparse.ArgumentTypeError("独立 runtime 资产缺少输出路径")
    return SeparateRuntimeAssetSpec(
        package_name=package_name,
        asset_path=Path(asset_path),
    )


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="将 bundle 导出为 Android jniLibs 和 runtime 资产",
    )
    parser.add_argument("--bundle", required=True, type=Path)
    parser.add_argument("--root-package", required=True)
    parser.add_argument("--root-package-version")
    parser.add_argument("--jni-lib-dir", required=True, type=Path)
    parser.add_argument("--runtime-asset", required=True, type=Path)
    parser.add_argument("--executable-entry", required=True)
    parser.add_argument("--packaged-executable-name", required=True)
    parser.add_argument(
        "--separate-runtime-asset",
        action="append",
        default=[],
        type=_parse_separate_runtime_asset,
        help="将指定 package 单独导出为 runtime 资产，格式为 <package>=<asset_path>",
    )
    return parser.parse_args()


def _copy_resolved_file(source: Path, destination: Path) -> None:
    resolved_source = source.resolve() if source.is_symlink() else source
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(resolved_source, destination)


def _write_crc32(file_path: Path, version_path: Path) -> None:
    checksum = 0
    with file_path.open("rb") as handle:
        while chunk := handle.read(8192):
            checksum = binascii.crc32(chunk, checksum)
    version_path.parent.mkdir(parents=True, exist_ok=True)
    version_path.write_text(format(checksum & 0xFFFFFFFF, "x"))


def _require_patchelf() -> str:
    """显式要求 patchelf 存在，用于收正运行时 ELF 的 RUNPATH。"""

    patchelf = shutil.which("patchelf")
    if patchelf is None:
        raise RuntimeError("Android runtime 导出需要 patchelf 来写入 RUNPATH")
    return patchelf


def _iter_runtime_shared_objects(runtime_root: Path) -> tuple[tuple[Path, str], ...]:
    """显式枚举运行时共享库及其目标 RUNPATH。"""

    shared_objects: list[tuple[Path, str]] = []

    lib_dir = runtime_root / "lib"
    if lib_dir.is_dir():
        for candidate in sorted(lib_dir.iterdir(), key=lambda item: item.name):
            if ".so" not in candidate.name:
                continue
            if not candidate.is_file():
                continue
            shared_objects.append((candidate, r"$ORIGIN"))

    dri_dir = lib_dir / "dri"
    if dri_dir.is_dir():
        for candidate in sorted(dri_dir.iterdir(), key=lambda item: item.name):
            if ".so" not in candidate.name:
                continue
            if not candidate.is_file():
                continue
            shared_objects.append((candidate, r"$ORIGIN/.."))

    return tuple(shared_objects)


def _normalize_runtime_runpath(runtime_root: Path) -> None:
    """显式把 runtime 树收正成可重定位 ELF 布局。

    历史上的 `.deb` 路径来自 Termux 包，因此运行时库一开始可能带有写死的绝对
    RUNPATH。当前默认资产来源已经是 `ghostty.tar` bundle，运行时会被解到应用
    私有目录，不能继续依赖任何外部前缀。这里按最终布局显式改成相对 RUNPATH：
    - lib/*.so      -> $ORIGIN
    - lib/dri/*.so -> $ORIGIN/..

    这样 Mesa vendor、Gallium 和 DRI driver 的传递依赖都会在 runtime 根内
    自洽解析，而不是再依赖宿主进程的全局库搜索行为。
    """

    patchelf = _require_patchelf()
    for shared_object, runpath in _iter_runtime_shared_objects(runtime_root):
        subprocess.run(
            [patchelf, "--set-rpath", runpath, str(shared_object)],
            check=True,
        )


def _create_runtime_asset(runtime_root: Path, runtime_asset: Path) -> None:
    runtime_asset.parent.mkdir(parents=True, exist_ok=True)
    if runtime_asset.exists():
        runtime_asset.unlink()

    with tarfile.open(runtime_asset, "w") as archive:
        for child in sorted(runtime_root.iterdir(), key=lambda item: item.name):
            # 当前 Android 运行时库仍有 Linux 风格版本化 soname。
            # 这类名字在 jniLibs/APK 合并链里不会稳定保留，因此当前补丁方案
            # 继续把 lib 目录留在 runtime.tar 中。长期目标仍是把所有运行时 .so
            # 收回 jniLibs，并从构建产物层修正 Android 目标库名和 DT_NEEDED。
            if child.name == "bin":
                continue
            archive.add(child, arcname=child.name, recursive=True)


def _export_executable(
    runtime_root: Path,
    jni_lib_dir: Path,
    executable_entry: str,
    packaged_executable_name: str,
) -> None:
    executable_path = runtime_root / executable_entry
    if not executable_path.exists() and not executable_path.is_symlink():
        raise RuntimeError(f"缺少可执行文件：{executable_path}")
    _copy_resolved_file(executable_path, jni_lib_dir / packaged_executable_name)


def main() -> None:
    args = _parse_args()
    bundle_path = args.bundle.resolve()
    jni_lib_dir = args.jni_lib_dir.resolve()
    runtime_asset = args.runtime_asset.resolve()

    if not bundle_path.is_file():
        raise RuntimeError(f"未找到 bundle：{bundle_path}")

    with tempfile.TemporaryDirectory(prefix="android-package-bundle-") as temp_dir:
        temp_root = Path(temp_dir)
        bundle_root = temp_root / "bundle"
        runtime_root = temp_root / "runtime"
        _extract_tar_to_dir(bundle_path, bundle_root)

        packages = _load_archives(bundle_root)
        root_package = _require_archive(packages, name=args.root_package)
        expected_version = args.root_package_version
        if expected_version is not None and root_package.identity.version != expected_version:
            raise RuntimeError(
                f"{args.root_package} 包版本不匹配："
                f"要求 {expected_version}，实际 {root_package.identity.version}",
            )
        separate_specs: tuple[SeparateRuntimeAssetSpec, ...] = tuple(
            SeparateRuntimeAssetSpec(
                package_name=spec.package_name,
                asset_path=spec.asset_path.resolve(),
            )
            for spec in args.separate_runtime_asset
        )
        separate_roots = {
            spec.package_name: _require_archive(packages, name=spec.package_name)
            for spec in separate_specs
        }
        separate_identities = frozenset(package.identity for package in separate_roots.values())
        if root_package.identity in separate_identities:
            raise RuntimeError("主程序包不能作为独立 runtime 资产导出")
        # 主运行时只剪掉独立资产的入口边。双方都依赖的库必须留在主运行时，
        # 即使不启用 Mesa 等可选后端，主程序也能找到这些库。
        main_runtime_packages = _resolve_install_order(
            root_package, packages, excluded_roots=separate_identities
        )
        main_identities = {package.identity for package in main_runtime_packages}
        separate_install_orders: dict[str, tuple[LoadedArchive, ...]] = {
            name: tuple(
                package
                for package in _resolve_install_order(package_root, packages)
                if package.identity not in main_identities
            )
            for name, package_root in separate_roots.items()
        }
        _materialize_runtime_tree(main_runtime_packages, runtime_root)
        _normalize_runtime_runpath(runtime_root)

        jni_lib_dir.mkdir(parents=True, exist_ok=True)
        _export_executable(
            runtime_root,
            jni_lib_dir,
            args.executable_entry,
            args.packaged_executable_name,
        )
        _create_runtime_asset(runtime_root, runtime_asset)
        _write_crc32(runtime_asset, runtime_asset.with_name(f"{runtime_asset.name}.version"))

        for spec in separate_specs:
            separate_runtime_root = temp_root / f"runtime-{spec.package_name}"
            _materialize_runtime_tree(
                separate_install_orders[spec.package_name],
                separate_runtime_root,
            )
            _normalize_runtime_runpath(separate_runtime_root)
            _create_runtime_asset(separate_runtime_root, spec.asset_path)
            _write_crc32(
                spec.asset_path,
                spec.asset_path.with_name(f"{spec.asset_path.name}.version"),
            )


if __name__ == "__main__":
    main()
