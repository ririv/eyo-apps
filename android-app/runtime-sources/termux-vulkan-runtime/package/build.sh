TERMUX_PKG_HOMEPAGE="https://github.com/lfdevs/mesa-for-android-container"
TERMUX_PKG_DESCRIPTION="Infinity Termux Android Vulkan runtime"
TERMUX_PKG_LICENSE="MIT"
TERMUX_PKG_LICENSE_FILE="docs/license.rst"
TERMUX_PKG_MAINTAINER="Infinity"
TERMUX_PKG_VERSION="26.3.0"
TERMUX_PKG_REVISION=1
_SOURCE_COMMIT=b3b32abb82af4d374fd35c7192a7f524a5fc8bd3
TERMUX_PKG_SRCURL="https://github.com/lfdevs/mesa-for-android-container/archive/${_SOURCE_COMMIT}.tar.gz"
TERMUX_PKG_SHA256=fb8cd7ca9c0eee38f3f239aeaed23ffe6cf751479499c8ff1ab3b185b23c03f3
TERMUX_PKG_DEPENDS="libandroid-shmem, libc++, libdrm, libwayland, libx11, libxshmfence, vulkan-loader-generic, zlib, zstd"
TERMUX_PKG_BUILD_DEPENDS="libwayland-protocols, libxrandr, xorgproto"
TERMUX_PKG_API_LEVEL=26

TERMUX_PKG_EXTRA_CONFIGURE_ARGS="
--cmake-prefix-path $TERMUX_PREFIX
-Dcpp_rtti=false
-Dgbm=disabled
-Dopengl=false
-Dllvm=disabled
-Dshared-llvm=disabled
-Dplatforms=x11,wayland
-Dgallium-drivers=
-Dxmlconfig=disabled
-Dvulkan-drivers=wrapper
-Db_ndebug=true
"

termux_step_post_get_source() {
    # Mesa wrap projects 不属于固定源码身份，依赖统一来自 Termux 软件包。
    rm -rf subprojects
}

termux_step_pre_configure() {
    termux_setup_cmake

    if [ "${TERMUX_ON_DEVICE_BUILD}" = "true" ]; then
        CFLAGS+=" --target=${TERMUX_HOST_PLATFORM}${TERMUX_PKG_API_LEVEL}"
    fi

    CPPFLAGS+=" -D__USE_GNU"
    LDFLAGS+=" -landroid-shmem"

    _WRAPPER_BIN=$TERMUX_PKG_BUILDDIR/_wrapper/bin
    mkdir -p "$_WRAPPER_BIN"
    if [ "$TERMUX_ON_DEVICE_BUILD" = "false" ]; then
        sed 's|@CMAKE@|'"$(command -v cmake)"'|g' \
            "$TERMUX_PKG_BUILDER_DIR/cmake-wrapper.in" \
            > "$_WRAPPER_BIN/cmake"
        chmod 0700 "$_WRAPPER_BIN/cmake"
        termux_setup_wayland_cross_pkg_config_wrapper
    fi
    export PATH="${_WRAPPER_BIN}:${PATH}"
}

termux_step_post_configure() {
    rm -f "$_WRAPPER_BIN/cmake"
}

termux_step_post_make_install() {
    local runtime_root="$TERMUX_PREFIX/lib/infinity-vulkan-runtime"
    local private_icd_directory="$runtime_root/share/vulkan/icd.d"

    mkdir -p \
        "$runtime_root/lib" \
        "$runtime_root/compat" \
        "$private_icd_directory"

    mv \
        "$TERMUX_PREFIX/lib/libvulkan_wrapper.so" \
        "$runtime_root/lib/libvulkan_wrapper.so"
    cp \
        "$TERMUX_PKG_BUILDDIR/src/android_stub/libnativewindow.so" \
        "$runtime_root/compat/libnativewindow.so"
    ln -s \
        /system/lib64/libbinder_ndk.so \
        "$runtime_root/compat/libbinder_ndk.so"

    rm -f "$TERMUX_PREFIX/share/vulkan/icd.d/wrapper_icd.${TERMUX_ARCH}.json"
    sed \
        -e "s|@TERMUX_PREFIX@|$TERMUX_PREFIX|g" \
        "$TERMUX_PKG_BUILDER_DIR/wrapper_icd.json.in" \
        > "$private_icd_directory/wrapper_icd.json"
    sed \
        -e "s|@PACKAGE_VERSION@|$TERMUX_PKG_FULLVERSION|g" \
        -e "s|@TERMUX_ARCH@|$TERMUX_ARCH|g" \
        "$TERMUX_PKG_BUILDER_DIR/runtime.json.in" \
        > "$runtime_root/runtime.json"
}
