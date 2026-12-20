import java.util.zip.ZipFile
import groovy.json.JsonSlurper
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

enum class GodotEdition { Editor, Player, PlayerExport }

val godotEdition = when (providers.gradleProperty("infinity.godot").orElse("player-export").get()) {
    "editor" -> GodotEdition.Editor
    "player" -> GodotEdition.Player
    "player-export" -> GodotEdition.PlayerExport
    else -> throw GradleException("-Pinfinity.godot 只接受 editor、player 或 player-export")
}

val godotGameTemplate by configurations.creating {
    isCanBeConsumed = false
}

val vncEnabled = findProject(":render-pipeline:vnc-viewer") != null

val webUiDist = providers.gradleProperty("infinity.webUiDistDir")
    .map(::file).orElse(rootProject.file("../../web-ui/packages/app-ui/dist"))
val appLinkConfig = providers.gradleProperty("infinity.appLinkConfigFile")
    .map(::file).orElse(rootProject.file("../../web-ui/packages/app-ui/app-link.json"))
val appLinkScheme = providers.fileContents(layout.file(appLinkConfig)).asText.map { json ->
    val scheme = (JsonSlurper().parseText(json) as? Map<*, *>)?.get("scheme")
    require(scheme is String && scheme.matches(Regex("[a-z][a-z0-9+.-]*"))) {
        "app-link.json 必须配置有效的深链接协议名"
    }
    scheme
}
val webUiNativePalette = webUiDist.map { it.resolve("infinity-native-palette.json") }
val webUiApprovalCodePalette = webUiDist.map { it.resolve("infinity-approval-code-palette.json") }
val verifyWebUiNativePalette by tasks.registering {
    inputs.files(webUiNativePalette, webUiApprovalCodePalette)
    doLast {
        check(webUiNativePalette.get().isFile) { "缺少原生配色资源，请先执行 npm run build -w @ririv/app-ui" }
        check(webUiApprovalCodePalette.get().isFile) { "缺少原生命令配色资源，请先执行 npm run build -w @ririv/app-ui" }
    }
}

tasks.named("preBuild") { dependsOn(verifyWebUiNativePalette) }

val webUiModule = rootProject.file("../../web-ui/packages/app-ui")
val verifySharedMobilePlatformRpc by tasks.registering(Exec::class) {
    val verifier = webUiModule.resolve("build/mobilePlatformRpc.mjs")
    inputs.files(
        verifier,
        webUiModule.resolve("src/lib/bridge/mobilePlatformRpc.ts"),
        webUiModule.resolve("src/lib/bridge/mobilePlatformMethods.generated.ts"),
        layout.projectDirectory.file("src/main/java/com/ririv/infinity/webui/SharedMobilePlatformRpc.kt"),
    )
    commandLine("node", verifier.absolutePath, "--check", "android")
}
tasks.named("preBuild") { dependsOn(verifySharedMobilePlatformRpc) }

val dictionaryHost = rootProject.file("../../dictionary-reader/host")
// 与项目其它原生库使用同一 ABI 选择，按组合隔离产物。
val dictionaryAbis = providers.gradleProperty("browserDriverAbis")
    .map { value -> value.split(",").map { it.trim() }.filter { it.isNotEmpty() } }
    .orElse(listOf("arm64-v8a", "x86_64"))
val dictionaryNative = dictionaryAbis.flatMap { abis ->
    layout.buildDirectory.dir("dictionary/${abis.joinToString("_")}/jniLibs")
}
val compileDictionaryNative by tasks.registering(Exec::class) {
    workingDir(dictionaryHost)
    inputs.files(fileTree(dictionaryHost) { exclude("target/**") })
    inputs.files(fileTree(dictionaryHost.parentFile) {
        include("Cargo.toml", "rust-toolchain.toml", "src/**", "search/Cargo.toml", "search/src/**")
    })
    inputs.property("abis", dictionaryAbis)
    inputs.property("androidRustFlags", providers.environmentVariable("CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS").orElse(""))
    outputs.dir(dictionaryNative)
    val targets = dictionaryAbis.get().flatMap { listOf("-t", it) }
    commandLine(listOf("cargo", "ndk") + targets + listOf(
        "-o", dictionaryNative.get().asFile.path, "build", "--release", "--locked",
    ))
}
tasks.named("preBuild") { dependsOn(compileDictionaryNative) }

val verifyFrontendSkills by tasks.registering {
    val skills = webUiDist.map { it.resolve("frontend-skills") }
    inputs.dir(skills)
    doLast {
        val packages = skills.get().listFiles().orEmpty()
        check(packages.isNotEmpty() && packages.all { it.resolve("SKILL.md").isFile }) {
            "Web 构建产物缺少完整的 frontend-skills 包，请先构建 @ririv/app-ui"
        }
    }
}
tasks.named("preBuild") { dependsOn(verifyFrontendSkills) }

abstract class StageGodotGameTemplate : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val template: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun stage() {
        val asset = outputDirectory.file("godot-game-template.apk").get().asFile
        template.singleFile.copyTo(asset, overwrite = true)
    }
}

abstract class GenerateInfinityShortcuts : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val template: RegularFileProperty

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val editorShortcut: RegularFileProperty

    @get:Input
    abstract val applicationId: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val shortcutXml = outputDirectory.file("xml/infinity_shortcuts.xml").get().asFile
        shortcutXml.parentFile.mkdirs()
        val shortcuts = template.get().asFile.readText()
            .replace("@editorShortcut@", editorShortcut.asFile.orNull?.readText().orEmpty())
            .replace("@applicationId@", applicationId.get())
        shortcutXml.writeText(shortcuts)
    }
}

android {
    namespace = "com.ririv.infinity"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ririv.eyo"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("eyo.versionCode").map { it.toInt() }.orElse(1).get()
        versionName = providers.gradleProperty("eyo.versionName").orElse("0.1.0").get()
        manifestPlaceholders["infinityAppLabel"] = "@string/app_name"
        manifestPlaceholders["appLinkScheme"] = appLinkScheme.get()
        buildConfigField("boolean", "VNC_ENABLED", vncEnabled.toString())
        buildConfigField("String", "APP_LINK_SCHEME", "\"${appLinkScheme.get()}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isJniDebuggable = false
            ndk { abiFilters += dictionaryAbis.get() }
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            // 调试签名与正式签名不同，用独立包名安装，不占用正式版的安装身份。
            applicationIdSuffix = ".debug"
            manifestPlaceholders["infinityAppLabel"] = "@string/app_name_debug"
        }
        create("debugServer") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".debugserver"
            manifestPlaceholders["infinityAppLabel"] = "@string/app_name_debug_server"
            versionNameSuffix = "-debugServer"
            matchingFallbacks += listOf("debug")
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("full") {
            dimension = "distribution"
            // 完整版需要直接执行 App 私有目录中安装的原生程序；目标 API 29 起系统禁止这种 execve。
            targetSdk = 28
            if (godotEdition == GodotEdition.Player) {
                applicationIdSuffix = ".godotplayer"
                manifestPlaceholders["infinityAppLabel"] = "Eyo Player"
            }
        }
        create("play") {
            dimension = "distribution"
            applicationIdSuffix = ".play"
        }
    }

    sourceSets {
        getByName("main") {
            assets.srcDir(webUiDist)
            // Rust 主机库由分发变体各自提供，禁止 Play 版误收完整版产物。
            jniLibs.setSrcDirs(emptyList<String>())
            jniLibs.srcDir(dictionaryNative)
        }
        getByName("full") {
            java.srcDir(when (godotEdition) {
                GodotEdition.Editor, GodotEdition.Player -> "src/godot-without-apk-export/java"
                GodotEdition.PlayerExport -> "src/godot-player-export/java"
            })
            // 指定发布宿主时替换默认路径，避免同时合入本地开发库。
            jniLibs.setSrcDirs(listOf(providers.gradleProperty("eyo.fullHostJniDir").orElse("src/full/jniLibs").get()))
            @Suppress("UNCHECKED_CAST")
            val runtimeBundle = rootProject.extra["androidRuntimeBundleDirectory"] as
                org.gradle.api.provider.Provider<java.io.File>
            assets.srcDir(runtimeBundle.map { bundle -> bundle.resolve("assets") })
            jniLibs.srcDir(runtimeBundle.map { bundle -> bundle.resolve("jniLibs") })
        }
        getByName("play") {
            jniLibs.srcDir("src/play/jniLibs")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // 旧版独立 Git 库不再有加载方，bridge 已静态链接 git-core。
            excludes += "**/libgit_core.so"
            keepDebugSymbols += "**/lib*_exec.so"
            useLegacyPackaging = true
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

abstract class GenerateNotices @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Internal abstract val artifacts: ListProperty<String>
    @get:Internal abstract val web: DirectoryProperty
    @get:Internal abstract val script: RegularFileProperty
    @get:Internal abstract val distribution: Property<String>
    @get:Internal abstract val vnc: Property<Boolean>
    @get:OutputDirectory abstract val destination: DirectoryProperty

    @TaskAction
    fun generate() {
        val manifest = temporaryDir.resolve("runtime.tsv")
        manifest.writeText(artifacts.get().sorted().joinToString("\n"))
        exec.exec {
            commandLine("python3", "-B", script.get().asFile, distribution.get(), web.get().asFile,
                destination.get().asFile, "--android-artifacts", manifest)
            if (vnc.get()) args("--vnc")
        }
    }
}

androidComponents {
    onVariants { variant ->
        val flavor = variant.productFlavors.single { it.first == "distribution" }.second
        val runtime = variant.runtimeConfiguration.incoming.artifactView {
            componentFilter { it is ModuleComponentIdentifier }
        }.artifacts
        val generate = tasks.register<GenerateNotices>("generate${variant.name.replaceFirstChar { it.uppercaseChar() }}Notices") {
            // 预编译宿主、Cargo 源码和各自的声明也会独立更新，不能只按 Gradle 的缓存判断。
            outputs.upToDateWhen { false }
            web.set(layout.dir(webUiDist))
            script.set(rootProject.file("../scripts/notices/build.py"))
            distribution.set(flavor)
            vnc.set(vncEnabled)
            if (flavor == "full") dependsOn(":godot-player:stageGodotWebAssets")
            artifacts.set(runtime.resolvedArtifacts.map { resolved ->
                resolved.map { "${it.id.componentIdentifier.displayName}\t${it.file.absolutePath}" }
            })
        }
        checkNotNull(variant.sources.assets).addGeneratedSourceDirectory(generate, GenerateNotices::destination)
    }

    onVariants(selector().withFlavor("distribution" to "full")) { variant ->
        // Godot 与完整运行时使用同一份 arm64 NDK libc++。
        variant.packaging.jniLibs.pickFirsts.add("**/arm64-v8a/libc++_shared.so")
        // 系统从快捷方式的 Intent 元素读取字面包名。
        val shortcuts = tasks.register<GenerateInfinityShortcuts>(
            "generate${variant.name.replaceFirstChar { it.uppercaseChar() }}Shortcuts",
        ) {
            template.set(layout.projectDirectory.file("src/full/infinity_shortcuts.xml"))
            if (godotEdition == GodotEdition.Editor) {
                editorShortcut.set(layout.projectDirectory.file("src/full/godot_editor_shortcut.xml"))
            }
            applicationId.set(variant.applicationId)
        }
        checkNotNull(variant.sources.res).addGeneratedSourceDirectory(shortcuts, GenerateInfinityShortcuts::outputDirectory)
        if (godotEdition == GodotEdition.PlayerExport) {
            val gameTemplate = tasks.register<StageGodotGameTemplate>(
                "stage${variant.name.replaceFirstChar { it.uppercaseChar() }}GodotGameTemplate",
            ) {
                template.from(godotGameTemplate)
            }
            checkNotNull(variant.sources.assets).addGeneratedSourceDirectory(gameTemplate, StageGodotGameTemplate::outputDirectory)
        }
    }
}

dependencies {
    implementation(project(":android-view-input"))
    implementation(project(":phone-control"))
    implementation(project(":agent-pointer-ui"))
    implementation(project(":android-agent-host"))
    implementation(project(":android-display-tools"))
    implementation(project(":display-pane"))
    implementation(project(":app-web-bridge"))
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation(platform("androidx.compose:compose-bom:2026.01.00"))
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.runtime:runtime-saveable")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.foundation:foundation-layout")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.animation:animation-core")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.google.android.material:material:1.13.0")
    implementation("org.jetbrains:markdown:0.7.18")
    implementation("com.akuleshov7:ktoml-core:0.7.1")
    implementation("com.akuleshov7:ktoml-file:0.7.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.9.0")
    implementation(project(":webview-host"))
    implementation(project(":explorer-preview"))
    implementation(project(":agent-viewport"))
    implementation(project(":termux-provider"))
    implementation(project(":uniffi-bindings"))
    implementation(project(":native-composer"))
    implementation(project(":floating-chat"))
    implementation(project(":render-pipeline:gui-bridge"))
    "fullImplementation"(project(":native-cli"))
    "fullImplementation"(project(":godot-player"))
    when (godotEdition) {
        GodotEdition.Editor -> {
            "fullImplementation"(project(":godot-editor"))
            "fullImplementation"(project(path = ":godot-editor", configuration = "editorEngine"))
        }
        GodotEdition.Player, GodotEdition.PlayerExport -> {
            "fullImplementation"(project(path = ":godot-player", configuration = "playerEngine"))
        }
    }
    if (godotEdition == GodotEdition.PlayerExport) {
        "fullImplementation"(project(":godot-apk-export"))
        godotGameTemplate(project(path = ":godot-game-template", configuration = "gameTemplate"))
    }
    implementation("androidx.webkit:webkit:1.15.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}

tasks.configureEach {
    if (name.startsWith("preFull") && name.endsWith("Build")) {
        dependsOn(rootProject.tasks.named("validateAndroidRuntimeBundle"))
    }
}

tasks.register("verifyDistributionBoundaries") {
    group = "verification"
    description = "验证 Play 与完整版的执行运行时依赖边界"

    doLast {
        fun projectDependencies(configurationName: String): Set<String> =
            configurations.getByName(configurationName)
                .incoming.resolutionResult.allComponents
                .mapNotNull { component ->
                    (component.id as? org.gradle.api.artifacts.component.ProjectComponentIdentifier)
                        ?.projectPath
                }
                .toSet()

        val play = projectDependencies("playReleaseRuntimeClasspath")
        val full = projectDependencies("fullReleaseRuntimeClasspath")
        check((":render-pipeline:vnc-viewer" in play) == vncEnabled)
        check((":render-pipeline:vnc-viewer" in full) == vncEnabled)
        val sharedHostModules = setOf(":phone-control", ":android-agent-host", ":app-web-bridge")
        check(play.containsAll(sharedHostModules))
        check(full.containsAll(sharedHostModules))
        check(":code-mode-webview" !in play)
        check(":runtime-provider-android-ipc" in play)
        check(":runtime-provider-client" in play)
        check(":termux-provider" in play)
        check(":uniffi-bindings" in play)
        check(":native-composer" in play)
        check(":floating-chat" in play)
        check(":native-cli" !in play)
        check(":godot-editor" !in play)
        check(":godot-player" !in play)
        check(":godot-apk-export" !in play)
        check(":runtime-provider-service" !in play)
        check(":code-mode-webview" !in full)
        check(":runtime-provider-android-ipc" in full)
        check(":native-cli" in full)
        check(":godot-player" in full)
        check((":godot-editor" in full) == (godotEdition == GodotEdition.Editor))
        check((":godot-apk-export" in full) == (godotEdition == GodotEdition.PlayerExport))
        check(":runtime-provider-service" !in full)
        check(":termux-provider" in full)
        check(":uniffi-bindings" in full)
        check(":native-composer" in full)
        check(":floating-chat" in full)
        check(":runtime-provider-client" in full)
    }
}

tasks.register("verifyPlayDebugApkBoundary") {
    group = "verification"
    description = "验证 Play APK 不包含完整 Runtime 产物"
    dependsOn("assemblePlayDebug")

    doLast {
        val apk = layout.buildDirectory
            .file("outputs/apk/play/debug/app-play-debug.apk")
            .get()
            .asFile
        check(apk.isFile) { "Play Debug APK 不存在：$apk" }
        val entries = mutableSetOf<String>()
        ZipFile(apk).use { zip ->
            val enumeration = zip.entries()
            while (enumeration.hasMoreElements()) {
                entries += enumeration.nextElement().name
            }
        }
        val forbidden = entries.filter { entry ->
            entry.startsWith("assets/rivetoo-runtime/") ||
                entry.substringAfterLast('/').startsWith("libpython") ||
                entry.substringAfterLast('/') in setOf("libnode_exec.so", "libgodot_android.so")
        }
        check(forbidden.isEmpty()) {
            "Play APK 混入了完整 Runtime 产物：${forbidden.joinToString()}"
        }
        check(entries.none { it.startsWith("assets/code-mode/") })
        check("assets/godot-game-template.apk" !in entries)
        check("lib/arm64-v8a/libinfinity_app_host.so" in entries)
    }
}

fun registerFullApkCheck(buildType: String, apkName: String) = tasks.register("verifyFull${buildType}ApkBoundary") {
    group = "verification"
    description = "验证完整版 APK 包含内置 Runtime"
    dependsOn("assembleFull$buildType")

    doLast {
        val apk = layout.buildDirectory
            .file("outputs/apk/full/${buildType.lowercase()}/$apkName")
            .get()
            .asFile
        check(apk.isFile) { "Full $buildType APK 不存在：$apk" }
        val entries = mutableSetOf<String>()
        ZipFile(apk).use { zip ->
            val enumeration = zip.entries()
            while (enumeration.hasMoreElements()) {
                entries += enumeration.nextElement().name
            }
        }
        check(entries.any { it.startsWith("assets/rivetoo-runtime/") })
        if (buildType == "Release") {
            check("assets/THIRD_PARTY_NOTICES.txt" in entries)
            val composerPetEnabled = providers.environmentVariable("EYO_BUILD_FEATURES").orNull
                ?.split(',')?.any { it.trim() == "composer-pet" } == true
            check(entries.any { it.startsWith("assets/composer-pet/") } == composerPetEnabled) {
                "Release 桌宠资源与 EYO_BUILD_FEATURES 不一致"
            }
            check(entries.none { it.endsWith(".map") && it.startsWith("assets/assets/") })
            check(entries.none { it.startsWith("lib/") && !it.startsWith("lib/arm64-v8a/") })
            for (library in listOf("browser_driver", "bridge", "dictionary_host", "gui_bridge", "pointer_gestures")) {
                check("lib/arm64-v8a/lib$library.so" in entries) { "Release 缺少 lib$library.so" }
            }
        }
        check(entries.any { it.substringAfterLast('/').startsWith("libpython") })
        check("lib/arm64-v8a/libnode_exec.so" in entries)
        check("lib/arm64-v8a/libgodot_android.so" in entries)
        check(entries.count { it.endsWith("/libgodot_android.so") } == 1)
        check(("assets/godot-game-template.apk" in entries) == (godotEdition == GodotEdition.PlayerExport))
        val canvasDemoLibraries = setOf("libskia.so", "libnapi-bridge.so", "libnapi_bridge.so")
        check(entries.none {
            it.startsWith("assets/rivetoo-runtime/infinity/node-app/") ||
                (it.startsWith("lib/") && it.substringAfterLast('/') in canvasDemoLibraries)
        }) { "Full APK 混入了画板 Demo 的资源或原生库" }
        val pythonAssets = "assets/rivetoo-runtime/cpython/3.13/lib/python3.13/"
        val pythonTestExtension = Regex("""lib_(?:_test\w*|_ctypes_test|_xxtestfuzz|xxlimited(?:_35)?|xxsubtype)\.cpython-.*\.so""")
        check(entries.none {
            it.startsWith("${pythonAssets}test/") ||
                it.startsWith("${pythonAssets}idlelib/idle_test/") ||
                (it.startsWith("lib/") && pythonTestExtension.matches(it.substringAfterLast('/')))
        }) { "Full APK 混入了 CPython 自测文件" }
        check(entries.none { it.startsWith("assets/code-mode/") })
        check("lib/arm64-v8a/libinfinity_app_host.so" in entries)
    }
}

registerFullApkCheck("Debug", "app-full-debug.apk")
registerFullApkCheck("Release", "app-full-release-unsigned.apk")
