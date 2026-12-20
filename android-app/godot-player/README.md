# Godot 项目播放器

`:godot-player` 提供系统文件选择器和 Godot 项目播放窗口。原生入口为 `GodotPlayer.pickPack(Activity)`。播放器把选中的 `.pck` 复制到应用缓存，然后在独立进程和任务栈中运行。项目脚本与应用共享应用权限，只打开信任的项目包。

## 选择引擎

构建 完整版 时，通过 `-Pinfinity.godot` 选择 Godot 的组成。

| 参数值 | Godot 组成 | `godot.export` 的 APK 格式 |
| --- | --- | --- |
| `player-export`（默认） | 运行时、APK 导出器和游戏模板 | 是 |
| `player` | 仅运行时，支持播放和 Agent 预览 | 否 |
| `editor` | 官方编辑器和运行时，共用一份引擎库 | 否 |

默认配置和 `editor` 都使用 完整版 的包名 `com.ririv.eyo`。签名相同时，两个配置可以覆盖更新并保留应用数据和已导出游戏的签名密钥。独立的 `player` 配置使用 **Eyo Player** 的桌面名称和包名 `com.ririv.eyo.godotplayer`，可以与 Full 并存。长按应用图标，选择「运行 Godot 项目包」。

## Agent 预览

完整版 的本机会话可用 `godot.preview`。Agent 直接在工作目录创建 `project.godot`、主场景和脚本，然后传入项目目录或 `.pck` 路径。项目位于会话工作目录时，传入 `{"path":"."}` 即可。

Android 播放器把源码目录封装成临时 ZIP，并在当前会话的 Android 副屏启动 Godot。使用前需在手机操控设置中授权并连接现有副屏后端。播放器为重建保留目标显示器 ID。项目中的原始素材可由脚本通过运行时加载接口读取。工具等待 Godot 进入主循环后返回启动状态，同时附上可读取的启动日志。

气泡图标从当前运行项目的 `application/config/icon` 取得，只读取预览 ZIP 或明文普通 PCK 中声明的那一个 `res://` 文件。支持 PNG、JPEG、WebP 和无需外部资源的 SVG。播放器进程限制输入大小和解码尺寸，把图标转为最多 96 × 96 像素并只交给对应的副屏任务。未配置图标时使用 Godot 图标；配置有误时保留 Godot 图标并记录诊断，不影响游戏启动。

在 RMX5062（Android 16）上通过本机 ADB 副屏后端验证了首次预览、替换预览和项目内重启。两次预览使用同一副屏 ID，项目内重启后继续从当前预览包加载。显示器选择使用 Android 的 [Activity 多屏启动规则](https://source.android.com/docs/core/display/multi_display/activity-launch)。

## 预览缓存

播放器仍可能按需读取当前的 ZIP 或 `.pck`，应用保留这份包以便继续运行或重启。播放器接手下一次预览后会清理旧预览的包和日志，即使新项目随后未能进入主循环。打包或启动调用在交给播放器前失败时，会直接清理本次的临时目录。

## 在手机上导出项目

Full 的本机会话通过 `godot.export` 选择导出格式。仅 `player-export` 提供 `apk`，所有 Full 的 Godot 组成提供 `web`、`pck` 和 `source`。`path` 和 `output` 均位于当前会话的工作目录，不能覆盖已有文件。

```json
{"path": "my-game", "format": "apk", "output": "exports/my-game.apk", "package_id": "com.example.mygame", "label": "我的游戏"}
```

`apk` 在手机上构建和签名独立的 Android arm64 APK。游戏外壳随应用打包，导出时从应用复制 Godot 运行库和 C++ 运行库。源项目沿用预览的打包方式，也可传入已有 Android 兼容 `.pck`。

`web` 输出包含官方单线程 Godot Web 模板和 `game.pck` 的 ZIP；解压后将包含 `index.html` 的目录部署到静态站点。Web 需要使用 Compatibility 渲染器，也可直接接受已有 Web 兼容 `.pck`。构建时仅从官方模板包获取当前版本的 Web 模板并校验 SHA-256，不下载全部平台模板。

`pck` 只输出运行资源包，不附带引擎。`source` 输出可继续编辑的源码 ZIP，不带引擎或 `.godot` 缓存。轻量导出不会进行素材导入：运行包只保留已有导入产物及项目资源，不会将 Android 导入产物转换成 Web 导入产物。

每个游戏包名在 Android Keystore 中有独立签名密钥。更新同一游戏时使用同一份应用安装和同一个包名，输出到新的 APK 路径。签名密钥存放在该手机的应用安装中。

## 构建运行时配置

在官方 Godot `4.7.2-stable` 源码目录中编译 Android arm64 运行模板。`disable_path_overrides=no` 允许运行时加载用户从 APK 外选择的项目包。

```bash
scons platform=android arch=arm64 target=template_release \
  disable_path_overrides=no optimize=size debug_symbols=no lto=none
```

在 Android 工程中构建 APK。Gradle 使用官方 Android 模板的 JVM 宿主和资源，并将原生库打进 Full。运行库默认从仓库根目录的 `build/godot-artifacts/godot-player-4.7.2/arm64-v8a/libgodot_android.so` 读取，放在别处时使用 `-Pinfinity.godotPlayerLibrary` 指定。

```bash
./gradlew :app:verifyFullDebugApkBoundary :app:verifyDistributionBoundaries \
  -Pinfinity.godotPlayerLibrary=/absolute/path/to/libgodot_android.so
```

仅播放构建使用 `-Pinfinity.godot=player`。完整编辑器构建使用 `-Pinfinity.godot=editor`，由 Gradle 获取 [编辑器引擎](../godot-editor/README.md)，无需准备上述运行库文件。
