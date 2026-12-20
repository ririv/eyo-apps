package com.ririv.infinity.runtimeprovider.app

import android.app.Application
import android.os.Build
import android.content.pm.PackageManager
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.ririv.infinity.prefixruntime.InstalledPrefixRuntime
import com.ririv.infinity.prefixruntime.PrefixRuntimeInstaller
import com.ririv.infinity.prefixruntime.applyEnvironment
import com.ririv.infinity.runtimeprovider.service.LaunchedRuntimeProviderProcess
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderAuthorization
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderAuthorizer
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderBinder
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderControlBinder
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderControlHost
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderProcessHost
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderProcessLauncher
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderWaylandBinder
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderWaylandClientRegistry
import java.io.File
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest

class RuntimeProviderApplication : Application() {
    private val waylandRegistry = RuntimeProviderWaylandClientRegistry()
    private lateinit var waylandControlFactory: RuntimeProviderWaylandControlFactory
    private lateinit var processHost: RuntimeProviderProcessHost
    private lateinit var controlHost: RuntimeProviderControlHost
    private lateinit var commandExecutor: RuntimeProviderCommandExecutor
    private lateinit var displayManager: RuntimeProviderDisplayManager
    private val runtimeLock = Any()
    @Volatile private var installedRuntime: InstalledPrefixRuntime? = null

    val executionBinder: RuntimeProviderBinder by lazy {
        RuntimeProviderBinder(authorizer, processHost)
    }
    val controlBinder: RuntimeProviderControlBinder by lazy {
        RuntimeProviderControlBinder(authorizer, controlHost)
    }
    val waylandBinder: RuntimeProviderWaylandBinder by lazy {
        RuntimeProviderWaylandBinder(authorizer, waylandRegistry)
    }

    private val authorizer = RuntimeProviderAuthorizer { caller ->
        if (packageManager.checkSignatures(caller.uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH) {
            RuntimeProviderAuthorization.Allowed
        } else {
            RuntimeProviderAuthorization.Denied("Runtime Provider 仅接受同一发布者签名的调用方")
        }
    }

    override fun onCreate() {
        super.onCreate()
        waylandControlFactory = RuntimeProviderWaylandControlFactory(
            cacheDir.resolve("w"),
            waylandRegistry,
        )
        processHost = RuntimeProviderProcessHost(
            launcher = RuntimeProviderProcessLauncher { caller -> launchExecServer(caller) },
            stderrSink = { line -> Log.d(TAG, "exec-server: $line") },
        )
        val chromium = RuntimeProviderChromium(filesDir.resolve("components/chromium-x11"))
        val virgl = RuntimeProviderVirgl(dataDir.resolve("v"), chromium)
        commandExecutor = RuntimeProviderCommandExecutor(::requireRuntime)
        val waylandLauncher = RuntimeProviderWaylandLauncher(
            File(applicationInfo.nativeLibraryDir, "libprovider_wayland_exec.so"),
            cacheDir.resolve("w"),
        )
        displayManager = RuntimeProviderDisplayManager(
            RuntimeProviderWaylandChannelProvider(waylandRegistry::openClientChannel),
        ) { request, channel -> commandExecutor.executeDisplay(request, channel, waylandLauncher, virgl) }
        controlHost = RuntimeProviderControlHost(
            handler = { caller, incoming ->
                when (val request = incoming.request) {
                    RuntimeProviderRequest.Describe -> RuntimeProviderCallResult.Success(
                        "{\"protocolVersion\":1,\"provider\":\"infinity-android\"," +
                            "\"providerVersion\":\"${BuildConfig.VERSION_NAME}\"," +
                            "\"architecture\":\"${providerArchitecture()}\"," +
                            "\"capabilities\":[\"provider.describe\",\"chromium.install\",\"command.exec\"," +
                            "\"display.open\",\"display.launch\",\"display.close\"]}",
                    )
                    is RuntimeProviderRequest.ChromiumInstall -> chromium.install(request)
                    is RuntimeProviderRequest.CommandExec -> commandExecutor.execute(request)
                    is RuntimeProviderRequest.DisplayOpen -> displayManager.open(caller, request)
                    is RuntimeProviderRequest.DisplayLaunch -> displayManager.launch(caller, request)
                    is RuntimeProviderRequest.DisplayClose -> displayManager.close(caller, request)
                    else -> RuntimeProviderCallResult.Failure(
                        code = -32601,
                        message = "当前 Runtime Provider 尚未实现该控制方法",
                        dataJson = null,
                    )
                }
            },
            errorSink = { line -> Log.e(TAG, line) },
        )
    }

    override fun onTerminate() {
        processHost.close()
        controlHost.close()
        displayManager.close()
        waylandControlFactory.close()
        waylandRegistry.close()
        super.onTerminate()
    }

    private fun launchExecServer(
        caller: com.ririv.infinity.runtimeprovider.service.RuntimeProviderCaller,
    ): LaunchedRuntimeProviderProcess {
        val runtime = requireRuntime()
        val lease = waylandControlFactory.open(caller)
        val adapter = runtime.prefix.resolve(runtime.manifest.processAdapter.executable)
        val builder = ProcessBuilder(
            buildList {
                add(adapter.absolutePath)
                addAll(runtime.manifest.processAdapter.arguments)
            },
        )
        builder.directory(runtime.prefix)
        val environment = builder.environment()
        val home = runtime.prefix.resolve("home").also(::ensurePrivateDirectory)
        val temporary = runtime.prefix.resolve("tmp").also(::ensurePrivateDirectory)
        environment["HOME"] = home.absolutePath
        environment["TMPDIR"] = temporary.absolutePath
        environment["XDG_RUNTIME_DIR"] = temporary.absolutePath
        environment["WAYLAND_DISPLAY"] = PROVIDER_WAYLAND_DISPLAY
        environment["INFINITY_WAYLAND_CONTROL_SOCKET"] = lease.path
        environment["CODEX_EXEC_SERVER_EXIT_ON_STDIN_CLOSE"] = "1"
        runtime.manifest.applyEnvironment(runtime.prefix, environment)
        environment["INFINITY_PROVIDER_DATA_DIR"] = dataDir.absolutePath
        val accessibilitySession = RuntimeProviderAccessibilitySession.start(
            runtime = runtime,
            home = home,
            runtimeDirectory = temporary,
        )
        accessibilitySession?.let { environment["DBUS_SESSION_BUS_ADDRESS"] = it.address }
        return try {
            LaunchedRuntimeProviderProcess(
                process = builder.start(),
                resource = AutoCloseable {
                    accessibilitySession?.close()
                    lease.close()
                },
            )
        } catch (error: Throwable) {
            accessibilitySession?.close()
            lease.close()
            throw error
        }
    }

    private fun requireRuntime(): InstalledPrefixRuntime = installedRuntime ?: synchronized(runtimeLock) {
        installedRuntime ?: installRuntime().also { installedRuntime = it }
    }

    private fun installRuntime(): InstalledPrefixRuntime {
        require(BuildConfig.PREFIX_RUNTIME_SHA256.isNotEmpty()) {
            "独立 Runtime Provider 构建缺少 Prefix Runtime SHA-256"
        }
        val execServer = File(applicationInfo.nativeLibraryDir, "libinfinity_exec_server.so")
        return assets.open("prefix-runtime.tar").use { archive ->
            PrefixRuntimeInstaller.install(
                archive = archive,
                expectedSha256 = BuildConfig.PREFIX_RUNTIME_SHA256,
                installRoot = filesDir.resolve("prefix-runtimes"),
                processAdapterExecutable = execServer,
            )
        }
    }

    private fun ensurePrivateDirectory(directory: File) {
        check(directory.mkdirs() || directory.isDirectory) { "无法创建运行时目录：$directory" }
        Os.chmod(directory.absolutePath, OsConstants.S_IRWXU)
    }

    private fun providerArchitecture(): String = when (val abi = Build.SUPPORTED_ABIS.firstOrNull()) {
        "arm64-v8a" -> "aarch64"
        "x86_64" -> "x86_64"
        else -> error("Runtime Provider 不支持当前 Android ABI：$abi")
    }

    private companion object {
        const val TAG = "InfinityRuntimeProvider"
    }
}
