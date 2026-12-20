# Godot 编辑器

构建 Android 完整版 时使用 `-Pinfinity.godot=editor`，可内置 Godot 4.7.2 的项目管理器与编辑器。长按 应用 的桌面图标，选择「Godot 编辑器」。窗口属于 应用，并在独立的 Android 进程和任务栈运行。原生代码可通过 `GodotEditor.open(Activity)` 打开同一窗口。

## 运行导出的项目包

长按 应用 的桌面图标，选择「运行 Godot 项目包」，再从系统文件选择器打开导出的 `.pck`。播放器由 [`:godot-player`](../godot-player/README.md) 提供，编辑器和播放器使用同一个 Godot 原生库。

## 构建产物

模块使用官方 `org.godotengine:godot-tools:4.7.2.stable` 的 Android 宿主代码。该 AAR 中的 `libgodot_android.so` 是模板构建，编辑器使用同版本官方 Android Editor AAB 中的 `arm64-v8a` 原生库。Gradle 在构建时下载 AAB 并校验固定的 SHA-256，将对应原生库与 AAR 的宿主合为可供应用打包的 `editorEngine` 产物。

```bash
./gradlew :app:verifyFullDebugApkBoundary :app:verifyDistributionBoundaries -Pinfinity.godot=editor
```

编辑器和播放器随 Android Full 分发，支持 `arm64-v8a`。独立 Godot Editor App 的系统文件入口、XR 和嵌入式游戏预览由它自己的 Android 宿主实现。
