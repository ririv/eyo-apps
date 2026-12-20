#!/usr/bin/env python3
"""Stage the VirGL install tree for Rivetoo Prefix Runtime packaging."""

import argparse
from pathlib import Path
import shutil


def stage(graphics: Path, launcher: Path, output: Path) -> None:
    for relative in (
        "bin/Xwayland",
        "bin/xkbcomp",
        "bin/virgl_test_server_android",
        "lib/virgl",
        "lib/dri",
        "share/X11/xkb",
        "share/glvnd/egl_vendor.d/50_mesa.json",
    ):
        if not (graphics / relative).exists():
            raise ValueError(f"VirGL 运行时缺少 {relative}")
    if not launcher.is_file():
        raise ValueError(f"VirGL 启动器不存在：{launcher}")
    if any((graphics / item).exists() for item in ("chromium", "lib/chromium", "lib/chromium-x11")):
        raise ValueError("VirGL 运行时目录不能包含 Chromium")

    output.mkdir()
    try:
        runtime = output / "opt/infinity/virgl"
        shutil.copytree(graphics, runtime, symlinks=True)
        launcher_destination = runtime / "bin/infinity-virgl-launcher"
        shutil.copyfile(launcher, launcher_destination)
        launcher_destination.chmod(0o755)
        binaries = output / "bin"
        binaries.mkdir()
        (binaries / "chromium").symlink_to("../opt/infinity/virgl/bin/infinity-virgl-launcher")
        overlay = Path(__file__).resolve().parents[1] / "runtime-provider-app/prefix-virgl"
        fonts = runtime / "etc/fonts"
        fonts.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(overlay / "fonts.conf", fonts / "fonts.conf")
    except Exception:
        shutil.rmtree(output)
        raise


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--graphics", type=Path, required=True)
    parser.add_argument("--launcher", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    arguments = parser.parse_args()
    stage(arguments.graphics, arguments.launcher, arguments.output)
