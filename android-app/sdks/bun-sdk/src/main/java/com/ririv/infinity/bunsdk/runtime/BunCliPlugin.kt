package com.ririv.infinity.bunsdk.runtime

import android.content.Context
import com.ririv.infinity.nativecli.CliEnvContribution
import com.ririv.infinity.nativecli.CliEnvPlan
import com.ririv.infinity.nativecli.NativeCliManager
import com.ririv.infinity.nativecli.NativeCliPlugin
import java.io.File

object BunCliPlugin : NativeCliPlugin {
    private const val BUN_LIB = "bun_exec"
    private const val BUN_ALIAS = "bun"

    override fun prepare(context: Context): CliEnvPlan {
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val installResult = NativeCliManager.installExecutable(context, BUN_LIB, listOf(BUN_ALIAS))
        val runtimeDir = BunRuntime.extractIfNeeded(context)
        return CliEnvPlan(
            owner = "bun",
            contributions = listOf(
                CliEnvContribution.PrependPath("PATH", listOf(installResult.binDir.absolutePath)),
                CliEnvContribution.PrependPath(
                    "LD_LIBRARY_PATH",
                    listOf(nativeLibDir.absolutePath, runtimeDir.absolutePath),
                ),
            ),
        )
    }
}
