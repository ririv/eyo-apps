#!/usr/bin/env python3

from __future__ import annotations

import argparse
import binascii
import shutil
import subprocess
from pathlib import Path


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="准备 Ghostty Android 的 GLib schema 运行时目录",
    )
    parser.add_argument("--schema-source-dir", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    parser.add_argument("--compiled-name", default="gschemas.compiled")
    return parser.parse_args()


def _copy_schema_inputs(schema_source_dir: Path, output_dir: Path) -> None:
    if not schema_source_dir.is_dir():
        raise RuntimeError(f"未找到 gtk4 schema 目录：{schema_source_dir}")

    output_dir.mkdir(parents=True, exist_ok=True)
    for candidate in sorted(schema_source_dir.iterdir(), key=lambda item: item.name):
        is_xml = candidate.suffix == ".xml"
        is_dtd = candidate.name == "gschema.dtd"
        if not is_xml and not is_dtd:
            continue
        shutil.copy2(candidate, output_dir / candidate.name)


def _write_crc32(file_path: Path, version_path: Path) -> None:
    checksum = 0
    with file_path.open("rb") as handle:
        while chunk := handle.read(8192):
            checksum = binascii.crc32(chunk, checksum)
    version_path.write_text(format(checksum & 0xFFFFFFFF, "x"))


def main() -> None:
    args = _parse_args()
    schema_source_dir = args.schema_source_dir.resolve()
    output_dir = args.output_dir.resolve()
    compiled_name = args.compiled_name

    if output_dir.exists():
        shutil.rmtree(output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)

    _copy_schema_inputs(schema_source_dir, output_dir)
    subprocess.run(
        [
            "glib-compile-schemas",
            "--strict",
            str(output_dir),
        ],
        check=True,
    )
    compiled_file = output_dir / compiled_name
    if not compiled_file.is_file():
        raise RuntimeError(f"glib schema 编译产物缺失：{compiled_file}")
    _write_crc32(compiled_file, output_dir / f"{compiled_name}.version")


if __name__ == "__main__":
    main()
