# Eyo Android

这个仓库包含 Eyo 的 Android 原生工程和打包脚本，由 [Eyo 总仓](https://github.com/ririv/Eyo) 以 `apps/` 子模块引入。iOS、iPadOS 和桌面应用源码不在本仓。

## 工程与构建依赖

Android 工程在 [android-app/](android-app/)，调试构建入口是 `./gradlew :app:assembleDebug`。单独克隆本仓可阅读 Android 源码，但不能独立构建完整应用：还需要总仓所锁定的 `web-ui/`、`agent-core/codex/`、`browser-driver/`、`render-pipeline/`、`git-explorer/` 和 `dictionary-reader/` 等兄弟目录。首批公开不包含全部共享依赖。

单独构建 Gradle 包前，先在 `web-ui/` 运行 `npm run build:local-app -w @ririv/app-ui` 准备前端资源。

Android Full 默认的正式版使用 `com.ririv.eyo`（Eyo）。Debug 使用独立包名 `com.ririv.eyo.debug`（Eyo Debug），Debug Server 使用 `com.ririv.eyo.debugserver`，可和正式版并装，各自保存配置和数据。旧包名 `com.ririv.infinity` 的安装不受影响，不自动迁移数据。

## Android 直装版发布构建

在 `apps/` 运行，使用 Python 3.11+、JDK 21、Android SDK、NDK、Rust Android arm64 目标、cargo-ndk、just 和已安装依赖的 Web 工作区。设置 `ANDROID_HOME`、`ANDROID_NDK_HOME`、`JAVA_HOME`。准备与仓库一致的 V8 sandbox 归档及绑定、Godot 4.7.2 arm64 Player 和 `android-app/runtime-bundle.toml` 对应的 Rivetoo 运行时包。先在 render-pipeline 按其 Wayland 构建指南准备 libxkbcommon 和键盘数据。

```sh
python3 scripts/android_release.py \
  --v8 "$V8_ARTIFACTS" --runtime-bundle "$ANDROID_RUNTIME_BUNDLE" \
  --godot-player "$GODOT_PLAYER_LIBRARY" --version-code 1 --version-name 0.1.0
```

此入口针对 Full、arm64-v8a、Godot Player + APK 导出。它构建 Rust 宿主、浏览器驱动、Git、手势和 Wayland，使用本地 App 的 Web 资源，开启由 Codex 管理的 ChatGPT 登录，不启用其他可选实验功能或 VNC。浏览器使用仓库中提交的注入脚本，修改注入源码后需先在 `browser-driver/browser-driver-rs` 中运行 `npm run build` 并核对产物。Gradle 编译词典、核验运行时和依赖边界，按发行变体打包离线许可。可用 `--work` 指定专用中间目录，`--gradle-offline` 仅控制 Gradle，Waypipe 构建仍需下载已锁定摘要的源包。

默认输出为 `android-app/app/build/outputs/apk/full/release/app-full-release-unsigned.apk`。它未签名，不是 Play 商店包。签名时把 SDK Build Tools 加入 PATH，追加 `--keystore "$EYO_KEYSTORE" --key-alias eyo-release`，由签名工具从标准输入读取密码。签名验证后的文件为同目录的 `Eyo-arm64-v8a.apk`。不要将密钥、密码或本地配置提交到仓库。

对外分发时，在工作区外用 `git clone --branch 2.2.1 --recurse-submodules https://github.com/MuntashirAkon/spake2-java.git` 获取库源码，签名构建时再追加 `--relink-source "$SPAKE2_SOURCE"`，指向该检出目录。构建先单独生成不含该库的应用 DEX，再正常打包；将同目录下的 `Eyo-SPAKE2.zip` 和对应签名 APK 一起提供下载。脚本校验库和子模块的提交，按 APK 摘要绑定材料；不同签名及版本不能混用，重新构建前应先归档旧材料。重组步骤见 [重新组合说明](scripts/relink/README.md)。
