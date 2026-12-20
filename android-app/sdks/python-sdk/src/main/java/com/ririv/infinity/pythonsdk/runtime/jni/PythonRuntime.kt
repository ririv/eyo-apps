package com.ririv.infinity.pythonsdk.runtime.jni

import android.content.Context
import android.os.Build
import com.ririv.infinity.nativecli.runtime.RuntimeExtractor
import com.ririv.infinity.nativecli.runtime.RuntimeFingerprint
import com.ririv.infinity.pythonsdk.BuildConfig
import java.io.File

object PythonRuntime {
    private const val RUNTIME_ID = "python"
    private val PYTHON_VERSION = BuildConfig.PYTHON_VERSION
    private val supportedAbis = setOf("arm64-v8a") 
    private val initLock = Any()

    @Volatile
    private var initialized = false

    init {
        System.loadLibrary("pythonruntime_jni")
    }

    private fun selectAbi(): String {
        for (abi in Build.SUPPORTED_ABIS) {
            if (supportedAbis.contains(abi)) {
                return abi
            }
        }
        error("Unsupported ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
    }

    private fun createExtractor(context: Context): RuntimeExtractor {
        val abi = selectAbi()
        return RuntimeExtractor(
            context = context,
            runtimeId = RUNTIME_ID,
            version = PYTHON_VERSION,
            assetPath = "python/stdlib/$abi/stdlib.zip",
            abi = abi,
            fingerprint = RuntimeFingerprint.AssetValue("python/stdlib/$abi/stdlib.zip.version"),
        )
    }

    /**
     * 获取当前版本 Python 标准库的绝对路径
     */
    fun getRuntimeDir(context: Context): File {
        return createExtractor(context).getRuntimeDir()
    }

    fun initialize(context: Context) {
        if (initialized) return
        
        synchronized(initLock) {
            if (initialized) return
            
            val runtimeDir = createExtractor(context).extractIfNeeded()
            val sitePackagesDir = File(runtimeDir, "site-packages")
            sitePackagesDir.mkdirs()

            val pythonHome = runtimeDir.absolutePath
            val pythonPaths = arrayOf(runtimeDir.absolutePath, sitePackagesDir.absolutePath)
            
            nativeInitialize(pythonHome, pythonPaths)
            initialized = true
        }
    }

    fun runFile(
        context: Context,
        path: String,
        args: List<String> = emptyList(),
        env: Map<String, String> = emptyMap(),
        cwd: String? = null
    ): PythonResult {
        initialize(context)
        val argv = ArrayList<String>(args.size + 1)
        argv.add(path)
        argv.addAll(args)
        return nativeRunFile(path, argv.toTypedArray(), envToArray(env), cwd)
    }

    fun runCode(
        context: Context,
        code: String,
        args: List<String> = emptyList(),
        env: Map<String, String> = emptyMap(),
        cwd: String? = null
    ): PythonResult {
        initialize(context)
        val argv = ArrayList<String>(args.size + 1)
        argv.add("<string>")
        argv.addAll(args)
        return nativeRunCode(code, argv.toTypedArray(), envToArray(env), cwd)
    }

    private fun envToArray(env: Map<String, String>): Array<String> {
        if (env.isEmpty()) return emptyArray()
        return env.map { (k, v) -> "$k=$v" }.toTypedArray()
    }

    private external fun nativeInitialize(pythonHome: String, pythonPaths: Array<String>)
    private external fun nativeRunFile(path: String, argv: Array<String>, env: Array<String>, cwd: String?): PythonResult
    private external fun nativeRunCode(code: String, argv: Array<String>, env: Array<String>, cwd: String?): PythonResult
}
