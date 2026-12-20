apply(from = rootProject.file("gradle/external-command.gradle.kts"))
@Suppress("UNCHECKED_CAST")
val runExternalCommand = extra["runExternalCommand"] as (List<String>) -> Unit

// 从 extra 属性中读取版本号
val UNIFIED_PYTHON_VERSION = extra.get("pythonVersion") as String
val UNIFIED_PYTHON_SHORT_VERSION = extra.get("pythonShortVersion") as String

/**
 * 任务：preparePythonRuntime
 * 职责：调用 Python 脚本生成 JNI 模式下的标准库 stdlib.zip。
 */
val preparePythonRuntime = tasks.register("preparePythonRuntime") {
    val runtimeDirName = "python-runtime"
    val downloadsDir = layout.projectDirectory.dir("vendor/${runtimeDirName}/${UNIFIED_PYTHON_VERSION}")
    val assetsDir = layout.buildDirectory.dir("python-assets")
    val scriptFile = layout.projectDirectory.file("tools/prepare_jni_python.py").asFile

    inputs.dir(downloadsDir)
    inputs.file(scriptFile)
    outputs.dir(assetsDir)

    doLast {
        runExternalCommand(
            listOf(
                "python3",
                scriptFile.absolutePath,
                "--python-version",
                UNIFIED_PYTHON_VERSION,
                "--python-short-version",
                UNIFIED_PYTHON_SHORT_VERSION,
                "--downloads-dir",
                downloadsDir.asFile.absolutePath,
                "--assets-output-dir",
                assetsDir.get().asFile.absolutePath,
                "--abi",
                "arm64-v8a",
            )
        )
    }
}
