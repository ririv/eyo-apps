#!/usr/bin/env python3

from __future__ import annotations

import argparse
import shutil
import tempfile
import urllib.request
from pathlib import Path
import sys

BUILD_TOOLS_DIR = Path(__file__).resolve().parents[3] / "build_tools"
if str(BUILD_TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(BUILD_TOOLS_DIR))

from runtime_packaging_common import extract_archive, recreate_dir, write_crc32, write_zip_from_dir


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="准备 Python JNI 运行时标准库资产",
    )
    parser.add_argument("--python-version", required=True)
    parser.add_argument("--python-short-version", required=True)
    parser.add_argument("--downloads-dir", required=True, type=Path)
    parser.add_argument("--assets-output-dir", required=True, type=Path)
    parser.add_argument("--abi", required=True)
    return parser.parse_args()


def _download_if_missing(url: str, destination: Path) -> None:
    if destination.exists():
        return
    destination.parent.mkdir(parents=True, exist_ok=True)
    with urllib.request.urlopen(url) as response, destination.open("wb") as output:
        shutil.copyfileobj(response, output)


def _resolve_archive(
    *,
    python_version: str,
    downloads_dir: Path,
    archive_name: str,
) -> Path:
    archive_file = downloads_dir / archive_name
    if archive_file.exists():
        return archive_file

    exec_name = archive_name.replace("python-", "python-exec-", 1)
    exec_file = downloads_dir / exec_name
    if exec_file.exists():
        print(f"使用 Exec 包替代 Embed: {exec_file.name}")
        return exec_file

    url = f"https://www.python.org/ftp/python/{python_version}/{archive_name}"
    _download_if_missing(url, archive_file)
    return archive_file


def _normalize_prefix_layout(runtime_extract_dir: Path) -> Path:
    prefix_dir = runtime_extract_dir / "prefix"
    lib_dir = runtime_extract_dir / "lib"
    prefix_lib_dir = prefix_dir / "lib"

    if not prefix_lib_dir.exists() and lib_dir.exists():
        prefix_dir.mkdir(parents=True, exist_ok=True)
        lib_dir.rename(prefix_lib_dir)
        include_dir = runtime_extract_dir / "include"
        if include_dir.exists():
            include_dir.rename(prefix_dir / "include")

    return prefix_lib_dir


def main() -> None:
    args = _parse_args()
    python_version = args.python_version
    python_short_version = args.python_short_version
    downloads_dir = args.downloads_dir.resolve()
    assets_output_dir = args.assets_output_dir.resolve()
    abi = args.abi

    archive_name = f"python-{python_version}-aarch64-linux-android.tar.gz"
    archive_file = _resolve_archive(
        python_version=python_version,
        downloads_dir=downloads_dir,
        archive_name=archive_name,
    )
    if not archive_file.is_file():
        raise RuntimeError(f"missing Python runtime archive: {archive_file}")

    with tempfile.TemporaryDirectory(prefix="python-jni-assets-") as temp_dir:
        temp_root = Path(temp_dir)
        runtime_extract_dir = temp_root / abi
        extract_archive(archive_file, runtime_extract_dir)

        prefix_lib_dir = _normalize_prefix_layout(runtime_extract_dir)
        stdlib_dir = prefix_lib_dir / f"python{python_short_version}"
        if not stdlib_dir.is_dir():
            raise RuntimeError(f"missing stdlib dir: {stdlib_dir}")

        assets_out_dir = assets_output_dir / "python" / "stdlib" / abi
        recreate_dir(assets_out_dir)

        zip_file = assets_out_dir / "stdlib.zip"
        write_zip_from_dir(stdlib_dir, zip_file)
        crc32 = write_crc32(zip_file, assets_out_dir / "stdlib.zip.version")
        print(f"prepared Python JNI stdlib zip (CRC32: {crc32}): {zip_file}")


if __name__ == "__main__":
    main()
