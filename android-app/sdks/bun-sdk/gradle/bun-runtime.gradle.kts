apply(from = rootProject.file("gradle/external-command.gradle.kts"))
@Suppress("UNCHECKED_CAST")
val runExternalCommand = extra["runExternalCommand"] as (List<String>) -> Unit

val bunRuntimeTarball = providers.gradleProperty("bunRuntimeTarball")
    .map { rootProject.file(it) }

tasks.register("prepareBunRuntime") {
    val scriptFile = layout.projectDirectory.file("tools/prepare_bun_runtime.py").asFile
    val jniLibsDir = layout.buildDirectory.dir("bun-jniLibs")
    val assetsDir = layout.buildDirectory.dir("bun-assets")

    inputs.file(bunRuntimeTarball)
    inputs.file(scriptFile)
    outputs.dir(jniLibsDir)
    outputs.dir(assetsDir)

    doLast {
        runExternalCommand(
            listOf(
                "python3",
                scriptFile.absolutePath,
                "--archive",
                bunRuntimeTarball.get().absolutePath,
                "--jni-output-dir",
                jniLibsDir.get().asFile.absolutePath,
                "--assets-output-dir",
                assetsDir.get().asFile.absolutePath,
                "--abi",
                "arm64-v8a",
            )
        )
    }
}
