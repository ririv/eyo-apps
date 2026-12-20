import org.gradle.api.tasks.PathSensitivity

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

object GhosttyWaylandRuntimeComponent {
    const val packageVersion: String = "1.4.0"
    const val rootPackageName: String = "ghostty"
    const val separateMesaPackageName: String = "mesa"
    const val abi: String = "arm64-v8a"
    const val packagedExecutableName: String = "libghostty_exec.so"
    const val runtimeAssetFileName: String = "runtime.tar"
    const val mesaRuntimeAssetFileName: String = "mesa-runtime.tar"
    const val glibSchemaRelativeDir: String = "glib/share/glib-2.0/schemas"
    const val glibSchemaCompiledName: String = "gschemas.compiled"
}

val localGhosttyInputsDir = layout.projectDirectory.dir("local-inputs")
val defaultGtkSchemaDirPath = localGhosttyInputsDir.dir("gtk4-schemas").asFile.absolutePath

val runtimeAssetPath =
    "ghostty/${GhosttyWaylandRuntimeComponent.abi}/${GhosttyWaylandRuntimeComponent.runtimeAssetFileName}"
val mesaRuntimeAssetPath =
    "ghostty/${GhosttyWaylandRuntimeComponent.abi}/${GhosttyWaylandRuntimeComponent.mesaRuntimeAssetFileName}"

val ghosttyBundlePath = providers.gradleProperty("ghosttyWaylandBundle")
val defaultBundlePackagerPath =
    layout.projectDirectory.dir("../tools").file("android_bundle_asset_exporter.py").asFile.absolutePath
val ghosttyBundlePackagerPath =
    providers.gradleProperty("ghosttyWaylandBundlePackager").orElse(defaultBundlePackagerPath)
val defaultGlibRuntimePreparerPath =
    layout.projectDirectory.dir("tools").file("prepare_glib_runtime.py").asFile.absolutePath
val ghosttyGlibRuntimePreparerPath =
    providers.gradleProperty("ghosttyWaylandGlibRuntimePreparer").orElse(defaultGlibRuntimePreparerPath)
val gtkSchemaDirPath =
    providers.gradleProperty("ghosttyWaylandGtkSchemaDir").orElse(defaultGtkSchemaDirPath)
val ghosttyAssetsDir = layout.buildDirectory.dir("ghostty-wayland-assets")
val ghosttyJniLibsDir = layout.buildDirectory.dir("ghostty-wayland-jniLibs")

fun requireRegularFile(path: String, description: String) =
    file(path).also { candidate ->
        if (!candidate.isFile) {
            throw GradleException("未找到$description：${candidate.absolutePath}")
        }
    }

fun requireDirectory(path: String, description: String) =
    file(path).also { candidate ->
        if (!candidate.isDirectory) {
            throw GradleException("未找到$description：${candidate.absolutePath}")
        }
    }

fun runPythonScript(
    script: java.io.File,
    args: List<String>,
    failureMessage: String,
) {
    val process =
        ProcessBuilder(
            buildList {
                add("python3")
                add(script.absolutePath)
                addAll(args)
            },
        )
            .redirectErrorStream(true)
            .start()
    process.inputStream.bufferedReader().useLines { lines -> lines.forEach(::println) }
    val exitCode = process.waitFor()
    if (exitCode != 0) {
        throw GradleException("$failureMessage，exitCode=$exitCode")
    }
}

android {
    namespace = "com.ririv.infinity.ghosttywayland"
    compileSdk = 36

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        minSdk = 26
        buildConfigField(
            "String",
            "GHOSTTY_RUNTIME_ASSET_PATH",
            "\"$runtimeAssetPath\"",
        )
        buildConfigField(
            "String",
            "GHOSTTY_MESA_RUNTIME_ASSET_PATH",
            "\"$mesaRuntimeAssetPath\"",
        )
        buildConfigField(
            "String",
            "GHOSTTY_RUNTIME_VERSION",
            "\"${GhosttyWaylandRuntimeComponent.packageVersion}\"",
        )
        buildConfigField(
            "String",
            "GHOSTTY_MESA_RUNTIME_VERSION",
            "\"${GhosttyWaylandRuntimeComponent.packageVersion}\"",
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        debug {}
    }

    sourceSets["main"].assets.srcDir(ghosttyAssetsDir)
    sourceSets["main"].jniLibs.srcDir(ghosttyJniLibsDir)
}

dependencies {
    implementation(project(":graphics-launch-config"))
    implementation(project(":render-pipeline:gui-bridge"))
    api(project(":native-cli"))
    implementation("androidx.core:core-ktx:1.17.0")
}

val prepareGhosttyWaylandRuntime = tasks.register("prepareGhosttyWaylandRuntime") {
    val assetOutputDir = ghosttyAssetsDir.map {
        it.dir("ghostty/${GhosttyWaylandRuntimeComponent.abi}")
    }
    val jniLibOutputDir = ghosttyJniLibsDir.map {
        it.dir(GhosttyWaylandRuntimeComponent.abi)
    }

    inputs.file(ghosttyBundlePath.map { file(it) })
        .optional()
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.property("ghosttyPackageVersion", GhosttyWaylandRuntimeComponent.packageVersion)
    inputs.file(ghosttyBundlePackagerPath.map { file(it) })
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(ghosttyGlibRuntimePreparerPath.map { file(it) })
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(gtkSchemaDirPath.map { file(it) })
        .withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(assetOutputDir)
    outputs.dir(jniLibOutputDir)

    doLast {
        val bundleFile =
            ghosttyBundlePath.orNull?.let { file(it) }
                ?: throw GradleException(
                    "缺少 -PghosttyWaylandBundle=/abs/path/to/ghostty.tar",
                )
        val bundlePackager = requireRegularFile(ghosttyBundlePackagerPath.get(), " Android package bundle 导出器")
        val glibRuntimePreparer = requireRegularFile(ghosttyGlibRuntimePreparerPath.get(), " GLib runtime 准备脚本")
        val gtkSchemaSourceDir = requireDirectory(gtkSchemaDirPath.get(), " gtk4 schema 目录")
        if (!bundleFile.isFile) {
            throw GradleException("未找到 package bundle：${bundleFile.absolutePath}")
        }

        val outputDir = assetOutputDir.get().asFile
        if (outputDir.exists()) {
            outputDir.deleteRecursively()
        }
        outputDir.mkdirs()

        val jniDir = jniLibOutputDir.get().asFile
        if (jniDir.exists()) {
            jniDir.deleteRecursively()
        }
        jniDir.mkdirs()

        val runtimeAssetFile = outputDir.resolve(GhosttyWaylandRuntimeComponent.runtimeAssetFileName)
        val mesaRuntimeAssetFile =
            outputDir.resolve(GhosttyWaylandRuntimeComponent.mesaRuntimeAssetFileName)
        runPythonScript(
            script = bundlePackager,
            args =
                listOf(
                    "--bundle",
                    bundleFile.absolutePath,
                    "--root-package",
                    GhosttyWaylandRuntimeComponent.rootPackageName,
                    "--root-package-version",
                    GhosttyWaylandRuntimeComponent.packageVersion,
                    "--jni-lib-dir",
                    jniDir.absolutePath,
                    "--runtime-asset",
                    runtimeAssetFile.absolutePath,
                    "--separate-runtime-asset",
                    "${GhosttyWaylandRuntimeComponent.separateMesaPackageName}=${mesaRuntimeAssetFile.absolutePath}",
                    "--executable-entry",
                    "bin/ghostty",
                    "--packaged-executable-name",
                    GhosttyWaylandRuntimeComponent.packagedExecutableName,
                ),
            failureMessage = "Android package bundle 导出失败",
        )

        val glibSchemaOutputDir =
            outputDir.resolve(GhosttyWaylandRuntimeComponent.glibSchemaRelativeDir)
        runPythonScript(
            script = glibRuntimePreparer,
            args =
                listOf(
                "--schema-source-dir",
                gtkSchemaSourceDir.absolutePath,
                "--output-dir",
                glibSchemaOutputDir.absolutePath,
                "--compiled-name",
                GhosttyWaylandRuntimeComponent.glibSchemaCompiledName,
            ),
            failureMessage = "GLib runtime 准备失败",
        )
    }
}

tasks.named("preBuild") {
    dependsOn(prepareGhosttyWaylandRuntime)
}
