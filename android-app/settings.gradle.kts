pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter {
                includeGroup("com.github.MuntashirAkon")
                includeGroup("com.github.MuntashirAkon.spake2-java")
            }
        }
    }
}

rootProject.name = "AndroidApp"
include(":app", ":native-cli", ":sdks:python-sdk",
    ":sdks:bun-sdk",
    ":browser-driver", ":android-browser-shell", ":android-browser-demo", ":git-explorer-demo",
    ":demo:bun-host-demo", ":render-pipeline:gui-bridge",
    ":pointer-input", ":webview-host",
    ":runtime-provider-protocol", ":runtime-provider-android-ipc", ":runtime-provider-client", ":runtime-provider-service",
    ":prefix-runtime-android", ":runtime-provider-app",
    ":explorer-preview", ":git-explorer-shell", ":agent-viewport")
include(":display-pane")
include(":demo:remote-guidance")
include(":virtual-display")
include(":ghostty-wayland")
include(":graphics-launch-config")
include(":godot-player", ":godot-editor", ":godot-apk-export", ":godot-game-template", ":demo:godot-editor-demo")
include(":android-device-api")
include(":local-adb")
include(":android-privilege")
include(":phone-control")
include(":agent-pointer-ui")
include(":screen-guidance")
include(":android-agent-host")
include(":android-display-tools")
include(":app-web-bridge")
include(":android-view-input")
include(":termux-provider")
include(":uniffi-bindings")
include(":native-composer")
include(":floating-chat")
include(":viewport-chrome")

project(":browser-driver").projectDir = file("../../browser-driver/android")
project(":android-browser-shell").projectDir = file("../../browser-driver/android-browser-shell")
project(":android-browser-demo").projectDir = file("../../browser-driver/android-browser-demo")
project(":explorer-preview").projectDir = file("../../git-explorer/android/explorer-preview")
project(":git-explorer-shell").projectDir = file("../../git-explorer/android/git-explorer-shell")
project(":git-explorer-demo").projectDir = file("../../git-explorer/android/git-explorer-demo")
// 使用总仓的 render-pipeline；其它布局须显式指定实际目录。
val renderPipelineAndroidDir = file(
    providers.gradleProperty("infinity.renderPipelineAndroidDir")
        .orElse("../../render-pipeline/android")
        .get(),
)
val guiBridgeDir = renderPipelineAndroidDir.resolve("gui-bridge")
val pointerInputDir = renderPipelineAndroidDir.resolve("pointer-input")
check(guiBridgeDir.isDirectory && pointerInputDir.isDirectory) {
    "render-pipeline Android 目录不完整：$renderPipelineAndroidDir；请通过 " +
        "-Pinfinity.renderPipelineAndroidDir 指定实际目录。"
}
project(":render-pipeline").projectDir = renderPipelineAndroidDir
project(":render-pipeline:gui-bridge").projectDir = guiBridgeDir
val vncEnabled = providers.environmentVariable("EYO_BUILD_FEATURES")
    .map { features -> features.split(',').any { it.trim() == "vnc" } }
    .orElse(false)
    .get()
if (vncEnabled) {
    val vncViewerDir = renderPipelineAndroidDir.resolve("vnc-viewer")
    check(vncViewerDir.isDirectory) { "VNC 模块目录不存在：$vncViewerDir" }
    include(":render-pipeline:vnc-viewer")
    project(":render-pipeline:vnc-viewer").projectDir = vncViewerDir
}
project(":pointer-input").projectDir = pointerInputDir
