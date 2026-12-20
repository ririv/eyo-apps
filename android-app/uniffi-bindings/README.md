# UniFFI 绑定

## 模块职责

本模块只存放 `infinity-app-host` 生成的 Kotlin UniFFI 绑定。生成代码的包名保持 `uniffi.infinity_app_host`，Android 主 App 通过 Gradle 依赖使用它，不在本模块维护业务适配逻辑。

## 构建边界

绑定生成入口位于 `codex/codex-rs/infinity-app-host/justfile` 的 `android-bindgen`。生成时应覆盖本模块中的绑定文件，不应写回 `:app`。

本模块不打包 Rust `.so`。完整版和 Play 版的 `libinfinity_app_host.so` 仍由 `:app` 的各自分发变体提供；绑定模块只提供 Kotlin/JNA 类型。
