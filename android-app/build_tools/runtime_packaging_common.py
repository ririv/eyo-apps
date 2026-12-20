from __future__ import annotations

import binascii
import shutil
import tarfile
import zipfile
from pathlib import Path


def extract_archive(archive: Path, output_dir: Path) -> None:
    output_dir.mkdir(parents=True, exist_ok=True)
    if archive.name.endswith(".zip"):
        with zipfile.ZipFile(archive, "r") as handle:
            handle.extractall(output_dir)
        return
    with tarfile.open(archive, "r:*") as handle:
        handle.extractall(output_dir)


def copy_file(source: Path, destination: Path) -> None:
    if not source.is_file():
        raise RuntimeError(f"missing input file: {source}")
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, destination)


def copy_tree(source_dir: Path, destination_dir: Path) -> None:
    if not source_dir.exists():
        raise RuntimeError(f"missing input dir: {source_dir}")
    shutil.copytree(source_dir, destination_dir, dirs_exist_ok=True)


def recreate_dir(path: Path) -> None:
    if path.exists():
        shutil.rmtree(path)
    path.mkdir(parents=True, exist_ok=True)


def write_zip_from_dir(source_dir: Path, zip_path: Path) -> None:
    zip_path.parent.mkdir(parents=True, exist_ok=True)
    if zip_path.exists():
        zip_path.unlink()

    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        for file in sorted(source_dir.rglob("*")):
            if file.is_dir():
                continue
            archive.write(file, arcname=file.relative_to(source_dir).as_posix())


def write_crc32(file_path: Path, version_path: Path) -> str:
    checksum = 0
    with file_path.open("rb") as handle:
        while chunk := handle.read(8192):
            checksum = binascii.crc32(chunk, checksum)
    value = format(checksum & 0xFFFFFFFF, "x")
    version_path.write_text(value, encoding="utf-8")
    return value
