package com.ririv.infinity.runtimeprovider.app

import android.os.ParcelFileDescriptor
import com.ririv.infinity.prefixruntime.InstalledPrefixRuntime
import com.ririv.infinity.prefixruntime.applyEnvironment
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderDisplay
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderDisplayTarget
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.concurrent.thread
import org.json.JSONObject

/** 在独立 Provider 的 Prefix Runtime 中按 argv 执行命令。 */
internal class RuntimeProviderCommandExecutor(
    private val runtime: () -> InstalledPrefixRuntime,
) {
    fun execute(request: RuntimeProviderRequest.CommandExec): RuntimeProviderCallResult {
        if (request.display !is RuntimeProviderDisplay.None) {
            return RuntimeProviderCallResult.Failure(
                code = CAPABILITY_UNAVAILABLE,
                message = "command.exec 尚未连接图形会话；请使用 display.launch",
                dataJson = null,
            )
        }
        val builder = prepareProcess(
            installed = runtime(),
            workingDirectoryPath = request.workingDirectory,
            explicitEnvironment = request.environment,
        )
        builder.command(listOf(builder.resolveExecutable(request.program).absolutePath) + request.arguments)
        return collectResult(builder.start())
    }

    fun executeDisplay(
        request: RuntimeProviderRequest.DisplayLaunch,
        waylandChannel: ParcelFileDescriptor,
        launcher: RuntimeProviderWaylandLauncher,
        virgl: RuntimeProviderVirgl,
    ): RuntimeProviderCallResult {
        val process = waylandChannel.use { channel ->
            val installed = runtime()
            val builder = prepareProcess(
                installed = installed,
                workingDirectoryPath = request.workingDirectory,
                explicitEnvironment = request.environment,
                waylandDisplay = PROVIDER_WAYLAND_DISPLAY,
            )
            when (val target = request.target) {
                is RuntimeProviderDisplayTarget.Executable ->
                    builder.command(listOf(builder.resolveExecutable(target.program).absolutePath) + request.arguments)
                is RuntimeProviderDisplayTarget.VirglX11 ->
                    virgl.configure(builder, installed.prefix, builder.resolveExecutable(target.program), request.arguments)
                is RuntimeProviderDisplayTarget.ChromiumX11 ->
                    virgl.configureChromium(builder, installed.prefix, target, request.arguments)
            }
            launcher.start(builder, channel)
        }
        return collectResult(process)
    }

    private fun prepareProcess(
        installed: InstalledPrefixRuntime,
        workingDirectoryPath: String?,
        explicitEnvironment: Map<String, String>,
        waylandDisplay: String? = null,
    ): ProcessBuilder {
        val home = installed.prefix.resolve("home").also { directory ->
            check(directory.mkdirs() || directory.isDirectory) { "无法创建 Runtime HOME：$directory" }
        }
        val temporary = installed.prefix.resolve("tmp").also { directory ->
            check(directory.mkdirs() || directory.isDirectory) { "无法创建 Runtime 临时目录：$directory" }
        }
        val workingDirectory = workingDirectoryPath
            ?.let(::File)
            ?: home
        require(workingDirectory.isDirectory) { "工作目录不存在：$workingDirectory" }

        val builder = ProcessBuilder()
        val environment = builder.environment()
        environment["HOME"] = home.absolutePath
        environment["TMPDIR"] = temporary.absolutePath
        environment["XDG_RUNTIME_DIR"] = temporary.absolutePath
        waylandDisplay?.let { environment["WAYLAND_DISPLAY"] = it }
        installed.manifest.applyEnvironment(installed.prefix, environment)
        explicitEnvironment.forEach { (name, value) ->
            require(name !in RESERVED_ENVIRONMENT) { "不能覆盖 Provider 保留环境变量：$name" }
            environment[name] = value
        }
        builder.directory(workingDirectory)
        return builder
    }

    private fun collectResult(process: Process): RuntimeProviderCallResult {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val stdoutReader = thread(name = "runtime-provider-stdout") {
            process.inputStream.use { input -> input.copyTo(stdout) }
        }
        val stderrReader = thread(name = "runtime-provider-stderr") {
            process.errorStream.use { input -> input.copyTo(stderr) }
        }
        process.outputStream.close()
        val exitCode = process.waitFor()
        stdoutReader.join()
        stderrReader.join()
        return RuntimeProviderCallResult.Success(
            JSONObject()
                .put("exitCode", exitCode)
                .put("stdout", stdout.toString(Charsets.UTF_8.name()))
                .put("stderr", stderr.toString(Charsets.UTF_8.name()))
                .toString(),
        )
    }

    private fun ProcessBuilder.resolveExecutable(program: String): File {
        if ('/' in program) {
            val explicit = File(program).let { file ->
                if (file.isAbsolute) file else directory().resolve(program)
            }
            require(explicit.isFile && explicit.canExecute()) { "程序不存在或不可执行：$program" }
            return explicit
        }
        val executable = environment()["PATH"]
            .orEmpty()
            .split(File.pathSeparatorChar)
            .asSequence()
            .filter(String::isNotEmpty)
            .map { directory -> File(directory, program) }
            .firstOrNull { file -> file.isFile && file.canExecute() }
        return requireNotNull(executable) { "PATH 中找不到可执行程序：$program" }
    }

    private companion object {
        const val CAPABILITY_UNAVAILABLE = -32001
        val RESERVED_ENVIRONMENT = setOf(
            "HOME",
            "TMPDIR",
            "XDG_RUNTIME_DIR",
            "WAYLAND_DISPLAY",
            "WAYLAND_SOCKET",
            "INFINITY_WAYLAND_CONTROL_SOCKET",
        )
    }
}
