#!/usr/bin/env python3

from __future__ import annotations

import argparse
import tempfile
from pathlib import Path
import sys

BUILD_TOOLS_DIR = Path(__file__).resolve().parents[3] / "build_tools"
if str(BUILD_TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(BUILD_TOOLS_DIR))

from runtime_packaging_common import copy_file, extract_archive, recreate_dir, write_crc32, write_zip_from_dir


ICU_LIBRARIES = (
    "libicudata.so.78",
    "libicudata.so.78.2",
    "libicui18n.so.78",
    "libicui18n.so.78.2",
    "libicuuc.so.78",
    "libicuuc.so.78.2",
)


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="准备 Bun Android 运行时资产",
    )
    parser.add_argument("--archive", required=True, type=Path)
    parser.add_argument("--jni-output-dir", required=True, type=Path)
    parser.add_argument("--assets-output-dir", required=True, type=Path)
    parser.add_argument("--abi", required=True)
    return parser.parse_args()


def main() -> None:
    args = _parse_args()
    archive = args.archive.resolve()
    jni_output_dir = args.jni_output_dir.resolve()
    assets_output_dir = args.assets_output_dir.resolve()
    abi = args.abi

    if not archive.is_file():
        raise RuntimeError(f"missing Bun runtime archive: {archive}")

    with tempfile.TemporaryDirectory(prefix="bun-runtime-") as temp_dir:
        temp_root = Path(temp_dir)
        extract_root = temp_root / "extract"
        extract_archive(archive, extract_root)

        recreate_dir(jni_output_dir)
        jni_out_dir = jni_output_dir / abi
        jni_out_dir.mkdir(parents=True, exist_ok=True)

        copy_file(extract_root / "bin" / "bun", jni_out_dir / "libbun_exec.so")
        copy_file(extract_root / "lib" / "libc++_shared.so", jni_out_dir / "libc++_shared.so")

        runtime_stage_dir = temp_root / "runtime-root"
        runtime_stage_dir.mkdir(parents=True, exist_ok=True)
        for name in ICU_LIBRARIES:
            copy_file(extract_root / "lib" / name, runtime_stage_dir / name)

        assets_zip_dir = assets_output_dir / "bun" / abi
        recreate_dir(assets_zip_dir)

        zip_file = assets_zip_dir / "bun-runtime.zip"
        write_zip_from_dir(runtime_stage_dir, zip_file)
        crc32 = write_crc32(zip_file, assets_zip_dir / "bun-runtime.zip.version")
        print(f"prepared Bun runtime assets (CRC32: {crc32}): {zip_file}")


if __name__ == "__main__":
    main()
