# Infinity Termux Vulkan Runtime

该目录定义独立分发的 Termux 原生软件包 `infinity-vulkan-runtime`。它不属于
Infinity Android APK，也不会被 Gradle 打入 APK。

## 包职责

软件包只提供 Termux 图形进程访问 Android 系统 Vulkan 驱动所需的运行时：

- Mesa Android Vulkan wrapper；
- `libnativewindow.so` 兼容层；
- 指向系统 Binder NDK 的明确入口；
- 私有 Vulkan ICD 清单；
- 描述包能力与版本的 runtime manifest。

Xwayland、窗口管理、waypipe 和 Infinity 副屏仍由 Android 适配器组合。运行时包
不识别任何具体应用，也不负责启动图形程序。

## 构建

主机需要 Docker。执行：

```bash
./runtime-sources/termux-vulkan-runtime/build-package.sh
```

脚本固定 Termux package builder 与 Mesa wrapper 的源码提交，只构建 `aarch64`
软件包。成品位于：

```text
build/termux-vulkan-runtime/artifacts/
```

构建目录与 APK 构建彼此独立。生成 `.deb` 不会修改或重新打包 Android APK。

## 安装

开发机可把 `.deb` 传入 Termux 后执行：

```bash
pkg install ./infinity-vulkan-runtime_*.deb
```

正式发布应把 `.deb`、APT 索引与签名上传到独立软件源。Infinity Play 版只探测
已安装能力，不下载或安装该软件包。

## 稳定契约

包安装根目录固定为：

```text
$PREFIX/lib/infinity-vulkan-runtime
```

其中的 `runtime.json` 是包身份与能力清单。Android 适配器只有在清单和全部运行
时组件都存在时才启用 Vulkan；部分安装会明确失败，全部不存在时使用软件渲染。

当前链路使用 Android GPU 完成应用渲染，再通过 CPU-present WSI、Xwayland 和
共享内存 waypipe 传输最终帧。它不是 dma-buf 零拷贝。
