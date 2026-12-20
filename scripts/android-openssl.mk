# 只影响 openssl-src 的目标库编译；install_dev 仍安装到 Cargo 的构建目录。
ifneq ($(wildcard util/mkbuildinf.pl),)
ifneq ($(filter build_libs _build_libs,$(MAKECMDGOALS)),)
override ENGINESDIR := /usr/local/lib/engines-3
override MODULESDIR := /usr/local/lib/ossl-modules
endif

# 只对版本信息的生成规则隐藏本机工具链路径，编译命令仍使用 NDK 的完整参数。
crypto/buildinf.h: CC := clang
crypto/buildinf.h: LIB_CFLAGS := --target=aarch64-linux-android
crypto/buildinf.h: CPPFLAGS_Q :=
endif
