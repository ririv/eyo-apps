#!/usr/bin/env python3

from __future__ import annotations

import argparse
import json
import os
import shutil
import tarfile
import tempfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
from typing import IO


ARCHIVE_SCHEMA_VERSION = 9
ARCHIVE_MANIFEST_FILENAME = "archive-manifest.json"
ARCHIVES_DIRNAME = "archives"


@dataclass(frozen=True, slots=True)
class PackageId:
    name: str
    version: str
    entry_id: str | None
    options: tuple[str, ...]


@dataclass(frozen=True, slots=True)
class LoadedArchive:
    identity: PackageId
    archive_path: Path
    payload_format: str
    dependencies: tuple[PackageId, ...]


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="展开 bundle 闭包到最终 runtime 目录",
    )
    parser.add_argument("--bundle", required=True, type=Path)
    parser.add_argument("--root-package", required=True)
    parser.add_argument("--output-runtime-root", required=True, type=Path)
    return parser.parse_args()


def _safe_output_path(root: Path, relative_path: str) -> Path:
    archive_path = PurePosixPath(relative_path)
    if archive_path.is_absolute():
        raise RuntimeError(f"非法的归档路径：{relative_path}")

    candidate = root
    for part in archive_path.parts:
        if part in ("", "."):
            continue
        if part == "..":
            raise RuntimeError(f"非法的归档路径：{relative_path}")
        candidate = candidate / part

    return candidate


def _extract_tar_to_dir(archive_path: Path, output_dir: Path) -> None:
    output_dir.mkdir(parents=True, exist_ok=True)
    with tarfile.open(archive_path, "r:*") as tar:
        for member in tar.getmembers():
            target_path = _safe_output_path(output_dir, member.name)
            if member.isdir():
                target_path.mkdir(parents=True, exist_ok=True)
                continue
            if member.issym():
                target_path.parent.mkdir(parents=True, exist_ok=True)
                if target_path.exists() or target_path.is_symlink():
                    target_path.unlink()
                os.symlink(member.linkname, target_path)
                continue
            if member.islnk():
                source_path = _safe_output_path(output_dir, member.linkname)
                target_path.parent.mkdir(parents=True, exist_ok=True)
                if target_path.exists() or target_path.is_symlink():
                    target_path.unlink()
                os.link(source_path, target_path)
                continue
            if not member.isfile():
                raise RuntimeError(f"不支持的归档条目类型：{member.name}")

            extracted = tar.extractfile(member)
            if extracted is None:
                raise RuntimeError(f"无法读取归档条目：{member.name}")
            target_path.parent.mkdir(parents=True, exist_ok=True)
            if target_path.exists() or target_path.is_symlink():
                target_path.unlink()
            with extracted, target_path.open("wb") as output_file:
                shutil.copyfileobj(extracted, output_file)


def _extract_payload_to_dir(
    payload_stream: IO[bytes],
    payload_format: str,
    output_dir: Path,
) -> None:
    if payload_format != "tar":
        raise RuntimeError(f"不支持的 payload 格式：{payload_format}")
    output_dir.mkdir(parents=True, exist_ok=True)
    with tarfile.open(fileobj=payload_stream, mode="r|") as tar:
        for member in tar:
            target_path = _safe_output_path(output_dir, member.name)
            if member.isdir():
                target_path.mkdir(parents=True, exist_ok=True)
                continue
            if member.issym():
                target_path.parent.mkdir(parents=True, exist_ok=True)
                if target_path.exists() or target_path.is_symlink():
                    target_path.unlink()
                os.symlink(member.linkname, target_path)
                continue
            if member.islnk():
                source_path = _safe_output_path(output_dir, member.linkname)
                target_path.parent.mkdir(parents=True, exist_ok=True)
                if target_path.exists() or target_path.is_symlink():
                    target_path.unlink()
                os.link(source_path, target_path)
                continue
            if not member.isfile():
                raise RuntimeError(f"不支持的 payload 条目类型：{member.name}")

            extracted = tar.extractfile(member)
            if extracted is None:
                raise RuntimeError(f"无法读取 payload 条目：{member.name}")
            target_path.parent.mkdir(parents=True, exist_ok=True)
            if target_path.exists() or target_path.is_symlink():
                target_path.unlink()
            with extracted, target_path.open("wb") as output_file:
                shutil.copyfileobj(extracted, output_file)


def _required_string(data: dict[str, object], key: str, context: str) -> str:
    value = data.get(key)
    if not isinstance(value, str) or not value:
        raise RuntimeError(f"{context} 缺少有效的 {key}")
    return value


def _read_package_id(data: dict[str, object], context: str) -> PackageId:
    name = _required_string(data, "name", context)
    version = _required_string(data, "version", context)
    entry_id = data.get("entry_id")
    if entry_id is not None and (not isinstance(entry_id, str) or not entry_id):
        raise RuntimeError(f"{context} 的 entry_id 非法")
    options = data.get("options")
    if not isinstance(options, list) or not all(
        isinstance(option, str) and option for option in options
    ):
        raise RuntimeError(f"{context} 的 options 必须是非空字符串组成的数组")
    return PackageId(name, version, entry_id, tuple(options))


def _load_archives(bundle_root: Path) -> dict[PackageId, LoadedArchive]:
    archives_dir = bundle_root / ARCHIVES_DIRNAME
    registry_path = archives_dir / "registry.json"
    if not registry_path.is_file():
        raise RuntimeError(f"缺少归档注册表：{registry_path}")
    registry = json.loads(registry_path.read_text())
    if not isinstance(registry, dict):
        raise RuntimeError("归档注册表必须是对象")
    schema_version = registry.get("schema_version")
    if type(schema_version) is not int or schema_version != ARCHIVE_SCHEMA_VERSION:
        raise RuntimeError(f"不支持的归档注册表 schema_version：{schema_version}")
    entries = registry.get("archives")
    if not isinstance(entries, list):
        raise RuntimeError("归档注册表缺少 archives 数组")

    archives: dict[PackageId, LoadedArchive] = {}
    for index, entry in enumerate(entries):
        context = f"归档注册表第 {index} 项"
        if not isinstance(entry, dict):
            raise RuntimeError(f"{context}必须是对象")
        filename = _required_string(entry, "path", context)
        archive = _load_archive(_safe_output_path(archives_dir, filename))
        identity = _read_package_id(entry, context)
        if identity != archive.identity:
            raise RuntimeError(f"{context}与归档清单中的包身份不一致：{filename}")
        if identity in archives:
            raise RuntimeError(f"归档注册表包含重复的包身份：{identity}")
        archives[identity] = archive
    return archives


def _load_archive(archive_path: Path) -> LoadedArchive:
    manifest: object = None
    with tarfile.open(archive_path, "r:*") as archive:
        for member in archive.getmembers():
            if PurePosixPath(member.name).name != ARCHIVE_MANIFEST_FILENAME:
                continue
            manifest_file = archive.extractfile(member)
            if manifest_file is None:
                raise RuntimeError(f"无法读取归档清单：{archive_path}")
            with manifest_file:
                manifest = json.load(manifest_file)
            break
    if not isinstance(manifest, dict):
        raise RuntimeError(f"归档缺少有效的 {ARCHIVE_MANIFEST_FILENAME}：{archive_path}")
    version = manifest.get("schema_version")
    if type(version) is not int or version != ARCHIVE_SCHEMA_VERSION:
        raise RuntimeError(f"归档清单与注册表的 schema_version 不一致：{archive_path}")
    identity = _read_package_id(manifest, str(archive_path))
    payload_format = _required_string(manifest, "payload_format", str(archive_path))

    dependency_entries = manifest.get("dependencies", [])
    if not isinstance(dependency_entries, list):
        raise RuntimeError(f"归档清单的 dependencies 必须是数组：{archive_path}")
    dependencies: list[PackageId] = []
    for index, dependency in enumerate(dependency_entries):
        if not isinstance(dependency, dict):
            raise RuntimeError(f"归档清单的第 {index} 条依赖必须是对象：{archive_path}")
        dependencies.append(
            _read_package_id(dependency, f"{archive_path} 的第 {index} 条依赖")
        )
    return LoadedArchive(identity, archive_path, payload_format, tuple(dependencies))


def _require_archive(
    packages: dict[PackageId, LoadedArchive],
    *,
    name: str,
) -> LoadedArchive:
    matched_packages = [
        package
        for identity, package in packages.items()
        if identity.name == name
    ]
    if len(matched_packages) != 1:
        raise RuntimeError(
            f"归档注册表中 {name!r} 需要唯一匹配，实际有 {len(matched_packages)} 个",
        )
    return matched_packages[0]


def _resolve_install_order(
    root_package: LoadedArchive,
    packages: dict[PackageId, LoadedArchive],
    *,
    excluded_roots: frozenset[PackageId] = frozenset(),
) -> tuple[LoadedArchive, ...]:
    ordered: list[LoadedArchive] = []
    visited: set[PackageId] = set()

    def visit(package: LoadedArchive) -> None:
        package_key = package.identity
        if package_key in excluded_roots or package_key in visited:
            return
        visited.add(package_key)
        for dependency in package.dependencies:
            resolved = packages.get(dependency)
            if resolved is None:
                raise RuntimeError(f"{package_key} 缺少精确匹配的依赖包：{dependency}")
            visit(resolved)
        ordered.append(package)

    visit(root_package)
    return tuple(ordered)


def _materialize_runtime_tree(
    packages: tuple[LoadedArchive, ...],
    output_runtime_root: Path,
) -> None:
    if output_runtime_root.exists():
        shutil.rmtree(output_runtime_root)
    output_runtime_root.mkdir(parents=True, exist_ok=True)

    for package in packages:
        with tarfile.open(package.archive_path, "r:*") as package_tar:
            payload_member = next(
                (
                    member
                    for member in package_tar.getmembers()
                    if member.name.endswith("/payload.tar") or member.name == "payload.tar"
                ),
                None,
            )
            if payload_member is None:
                raise RuntimeError(f"归档缺少 payload.tar：{package.archive_path}")
            payload_stream = package_tar.extractfile(payload_member)
            if payload_stream is None:
                raise RuntimeError(f"无法读取 payload.tar：{package.archive_path}")
            with payload_stream:
                _extract_payload_to_dir(payload_stream, package.payload_format, output_runtime_root)


def main() -> None:
    args = _parse_args()
    bundle_path: Path = args.bundle.resolve()
    output_runtime_root: Path = args.output_runtime_root.resolve()
    if not bundle_path.is_file():
        raise RuntimeError(f"未找到 bundle：{bundle_path}")

    with tempfile.TemporaryDirectory(prefix="bundle-") as temp_dir:
        bundle_root = Path(temp_dir) / "bundle"
        _extract_tar_to_dir(bundle_path, bundle_root)
        packages = _load_archives(bundle_root)
        root_package = _require_archive(packages, name=args.root_package)
        install_order = _resolve_install_order(root_package, packages)
        _materialize_runtime_tree(install_order, output_runtime_root)


if __name__ == "__main__":
    main()
