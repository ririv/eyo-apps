package com.ririv.infinity.bunsdk.runtime

import android.content.Context
import android.os.Build
import com.ririv.infinity.bunsdk.BuildConfig
import com.ririv.infinity.nativecli.runtime.RuntimeExtractor
import com.ririv.infinity.nativecli.runtime.RuntimeFingerprint
import java.io.File

object BunRuntime {
    private const val RUNTIME_ID = "bun"
    private const val BUN_ALIAS = "bun"
    private const val PACKAGED_BUN_FILE_NAME = "libbun_exec.so"

    private fun getSelectedAbi(): String {
        val supported = setOf("arm64-v8a")
        for (abi in Build.SUPPORTED_ABIS) {
            if (supported.contains(abi)) return abi
        }
        error("Unsupported ABI: ${Build.SUPPORTED_ABIS.joinToString()}. Only arm64-v8a assets are provided.")
    }

    private fun createExtractor(context: Context): RuntimeExtractor {
        val abi = getSelectedAbi()
        return RuntimeExtractor(
            context = context,
            runtimeId = RUNTIME_ID,
            version = BuildConfig.BUN_VERSION,
            assetPath = "bun/$abi/bun-runtime.zip",
            abi = abi,
            fingerprint = RuntimeFingerprint.AssetValue("bun/$abi/bun-runtime.zip.version"),
        )
    }

    fun extractIfNeeded(context: Context): File {
        return createExtractor(context).extractIfNeeded()
    }

    fun getRuntimeDir(context: Context): File {
        return createExtractor(context).getRuntimeDir()
    }

    fun getPackagedExecutable(context: Context): File {
        return File(context.applicationInfo.nativeLibraryDir, PACKAGED_BUN_FILE_NAME)
    }

    fun getExecutable(context: Context): File {
        return File(context.filesDir, "bin/$BUN_ALIAS")
    }
}
