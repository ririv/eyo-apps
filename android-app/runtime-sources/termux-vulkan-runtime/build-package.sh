#!/usr/bin/env bash
set -euo pipefail

readonly PACKAGE_BUILDER_REPOSITORY="https://github.com/lfdevs/termux-packages.git"
readonly PACKAGE_BUILDER_COMMIT="ccb343319a590b7d0dc01b11fe6c164e97303521"
readonly PACKAGE_NAME="infinity-vulkan-runtime"

script_directory="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
project_directory="$(cd "$script_directory/../.." && pwd)"
work_directory="$project_directory/build/termux-vulkan-runtime"
builder_directory="$work_directory/termux-packages"
artifact_directory="$work_directory/artifacts"

mkdir -p "$work_directory" "$artifact_directory"

if [[ ! -d "$builder_directory/.git" ]]; then
    git clone --filter=blob:none --no-checkout \
        "$PACKAGE_BUILDER_REPOSITORY" \
        "$builder_directory"
    git -C "$builder_directory" fetch --depth 1 origin "$PACKAGE_BUILDER_COMMIT"
    git -C "$builder_directory" checkout --detach FETCH_HEAD
fi

actual_commit="$(git -C "$builder_directory" rev-parse HEAD)"
if [[ "$actual_commit" != "$PACKAGE_BUILDER_COMMIT" ]]; then
    printf 'Termux package builder 提交不匹配：期望=%s，实际=%s\n' \
        "$PACKAGE_BUILDER_COMMIT" \
        "$actual_commit" >&2
    exit 1
fi

package_directory="$builder_directory/packages/$PACKAGE_NAME"
mkdir -p "$package_directory"
rsync -a --delete "$script_directory/package/" "$package_directory/"

(
    cd "$builder_directory"
    ./scripts/run-docker.sh ./build-package.sh -a aarch64 "$PACKAGE_NAME"
)

shopt -s nullglob
packages=("$builder_directory/output/${PACKAGE_NAME}_"*_aarch64.deb)
shopt -u nullglob
if [[ "${#packages[@]}" -ne 1 ]]; then
    printf '期望生成一个 aarch64 软件包，实际找到 %s 个\n' "${#packages[@]}" >&2
    exit 1
fi

cp "${packages[0]}" "$artifact_directory/"
printf '%s\n' "$artifact_directory/$(basename "${packages[0]}")"
