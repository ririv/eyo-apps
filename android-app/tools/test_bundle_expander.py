from __future__ import annotations

import io
import json
import tarfile
import tempfile
import unittest
from collections.abc import Mapping
from pathlib import Path
from unittest.mock import patch

import android_bundle_asset_exporter as android_packager
from bundle_expander import (
    ARCHIVE_MANIFEST_FILENAME,
    ARCHIVE_SCHEMA_VERSION,
    _load_archives,
)


def _tar(files: dict[str, bytes]) -> bytes:
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w") as archive:
        for name, data in files.items():
            member = tarfile.TarInfo(name)
            member.size = len(data)
            archive.addfile(member, io.BytesIO(data))
    return buffer.getvalue()


def _archive(
    identity: Mapping[str, object],
    files: dict[str, bytes],
    *,
    dependencies: tuple[Mapping[str, object], ...] = (),
) -> bytes:
    metadata = {
        "schema_version": ARCHIVE_SCHEMA_VERSION,
        **identity,
        "payload_format": "tar",
        "dependencies": dependencies,
        "target": {"os": "android", "arch": "aarch64"},
    }
    return _tar(
        {
            ARCHIVE_MANIFEST_FILENAME: json.dumps(metadata).encode(),
            "payload.tar": _tar(files),
        }
    )


class PackageBundleTest(unittest.TestCase):
    def test_selects_exact_dependency_and_exports_mesa_separately(self) -> None:
        ghostty = {"name": "ghostty", "version": "1.3.1", "options": []}
        mesa = {"name": "mesa", "version": "26.0.4", "options": ["+wayland"]}
        renderer = {
            "name": "renderer",
            "version": "1",
            "entry_id": "wayland",
            "options": ["+gles"],
        }
        packages = (
            ("ghostty.tar", ghostty, {"bin/ghostty": b"executable"}, (renderer, mesa)),
            ("mesa.tar", mesa, {"lib/mesa-marker": b"mesa"}, (renderer,)),
            ("renderer.tar", renderer, {"lib/renderer-marker": b"exact"}, ()),
            (
                "other-entry.tar",
                {**renderer, "entry_id": "android-app"},
                {"lib/renderer-marker": b"wrong entry"},
                (),
            ),
            (
                "other-options.tar",
                {**renderer, "options": ["+vulkan"]},
                {"lib/renderer-marker": b"wrong options"},
                (),
            ),
        )
        bundle_members = {
            f"archives/{filename}": _archive(
                identity, payload, dependencies=dependencies
            )
            for filename, identity, payload, dependencies in packages
        }
        bundle_members["archives/registry.json"] = json.dumps(
            {
                "schema_version": ARCHIVE_SCHEMA_VERSION,
                "archives": [
                    {**identity, "path": filename, "products": "whole-install"}
                    for filename, identity, _, _ in packages
                ],
            }
        ).encode()
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            bundle = root / "ghostty.tar"
            bundle.write_bytes(_tar(bundle_members))
            runtime = root / "runtime.tar"
            mesa_runtime = root / "mesa-runtime.tar"
            jni_dir = root / "jni"
            argv = [
                "android_bundle_asset_exporter",
                "--bundle",
                str(bundle),
                "--root-package",
                "ghostty",
                "--jni-lib-dir",
                str(jni_dir),
                "--runtime-asset",
                str(runtime),
                "--separate-runtime-asset",
                f"mesa={mesa_runtime}",
                "--executable-entry",
                "bin/ghostty",
                "--packaged-executable-name",
                "libghostty_exec.so",
            ]
            with (
                patch("sys.argv", argv),
                patch.object(android_packager, "_normalize_runtime_runpath"),
            ):
                android_packager.main()

            self.assertEqual(
                (jni_dir / "libghostty_exec.so").read_bytes(), b"executable"
            )
            with tarfile.open(runtime) as archive:
                self.assertNotIn("lib/mesa-marker", archive.getnames())
                renderer_file = archive.extractfile("lib/renderer-marker")
                self.assertIsNotNone(renderer_file)
                assert renderer_file is not None
                self.assertEqual(renderer_file.read(), b"exact")
            with tarfile.open(mesa_runtime) as archive:
                self.assertIn("lib/mesa-marker", archive.getnames())
                self.assertNotIn("lib/renderer-marker", archive.getnames())
            self.assertTrue((root / "runtime.tar.version").is_file())
            self.assertTrue((root / "mesa-runtime.tar.version").is_file())

    def test_rejects_an_incompatible_registry_version(self) -> None:
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            archives_dir = root / "archives"
            archives_dir.mkdir()
            (archives_dir / "registry.json").write_text(
                json.dumps({"schema_version": 8, "archives": []})
            )

            with self.assertRaisesRegex(RuntimeError, "schema_version.*8"):
                _load_archives(root)
