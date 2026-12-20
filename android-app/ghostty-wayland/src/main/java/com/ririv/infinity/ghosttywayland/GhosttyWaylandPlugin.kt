package com.ririv.infinity.ghosttywayland

import android.content.Context
import com.ririv.infinity.graphicslaunchconfig.GraphicsBackend
import com.ririv.infinity.graphicslaunchconfig.GraphicsBackendSelector
import com.ririv.infinity.nativecli.CliEnvContribution
import com.ririv.infinity.nativecli.CliEnvPlan
import com.ririv.infinity.nativecli.NativeCliManager
import com.ririv.infinity.nativecli.NativeCliPlugin
import java.io.File

object GhosttyWaylandPlugin : NativeCliPlugin {
    private const val GHOSTTY_LIB = "ghostty_exec"
    private const val GHOSTTY_ALIAS = "ghostty"

    override fun prepare(context: Context): CliEnvPlan =
        prepare(context, GraphicsBackendSelector.select())

    val mesaLlvmPipe: NativeCliPlugin = object : NativeCliPlugin {
        override fun prepare(context: Context): CliEnvPlan =
            GhosttyWaylandPlugin.prepare(context, GraphicsBackend.MesaLlvmPipe)
    }

    private fun prepare(context: Context, graphicsBackend: GraphicsBackend): CliEnvPlan {
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val installResult = NativeCliManager.installExecutable(
            context,
            GHOSTTY_LIB,
            listOf(GHOSTTY_ALIAS),
        )
        val runtimeDir = GhosttyWaylandRuntime.extractIfNeeded(context)
        val mesaRuntimeDir = when (graphicsBackend) {
            GraphicsBackend.AndroidSystemEglGles -> null
            GraphicsBackend.MesaLlvmPipe -> GhosttyWaylandRuntime.extractMesaIfNeeded(context)
        }
        GhosttyWaylandRuntime.prepareGhosttyConfig(context)
        val glibRoot = GhosttyWaylandRuntime.prepareGlibRuntimeRoot(context)
        val fontconfigRoot = GhosttyWaylandRuntime.prepareFontconfigRoot(context, runtimeDir)
        val fixed = linkedMapOf<String, String>()
        GhosttyWaylandController.applyEnvironment(context, fixed)

        val shareDir = File(runtimeDir, "share")
        val resourcesDir = File(shareDir, "ghostty")
        val glibSchemaDir = File(glibRoot, "share/glib-2.0/schemas")
        val runtimeLibDir = File(runtimeDir, "lib")
        val mesaLibDir = mesaRuntimeDir?.let { File(it, "lib") }
        val mesaDriDir = mesaLibDir?.let { File(it, "dri") }
        val mesaVendorJson = mesaRuntimeDir?.let { File(it, "share/glvnd/egl_vendor.d/50_mesa.json") }

        fixed["GHOSTTY_RESOURCES_DIR"] = resourcesDir.absolutePath
        fixed["FONTCONFIG_PATH"] = fontconfigRoot.absolutePath
        fixed["FONTCONFIG_FILE"] = File(fontconfigRoot, "fonts.conf").absolutePath
        fixed["GSETTINGS_SCHEMA_DIR"] = glibSchemaDir.absolutePath
        fixed["G_DBUS_MACHINE_ID_FILE"] = File(glibRoot, "var/lib/dbus/machine-id").absolutePath
        if (mesaDriDir?.isDirectory == true) fixed["LIBGL_DRIVERS_PATH"] = mesaDriDir.absolutePath
        if (mesaVendorJson?.isFile == true) {
            fixed["__EGL_VENDOR_LIBRARY_FILENAMES"] = mesaVendorJson.absolutePath
        }
        when (graphicsBackend) {
            GraphicsBackend.AndroidSystemEglGles -> {
                fixed["GHOSTTY_GRAPHICS_BACKEND"] = "android-system-egl-gles"
            }
            GraphicsBackend.MesaLlvmPipe -> {
                fixed["GHOSTTY_GRAPHICS_BACKEND"] = "mesa-llvmpipe"
                fixed["MESA_LOADER_DRIVER_OVERRIDE"] = "swrast"
                fixed["GALLIUM_DRIVER"] = "llvmpipe"
                fixed["LIBGL_ALWAYS_SOFTWARE"] = "1"
            }
        }
        fixed["EGL_PLATFORM"] = "wayland"
        fixed["NO_AT_BRIDGE"] = "1"
        fixed["GTK_USE_PORTAL"] = "0"
        fixed["GHOSTTY_LOG"] = "stderr=true"

        return CliEnvPlan(
            owner = "ghostty-wayland",
            contributions = buildList {
                add(
                    CliEnvContribution.PrependPath(
                        "PATH",
                        listOf(installResult.binDir.absolutePath),
                    ),
                )
                add(
                    CliEnvContribution.PrependPath(
                        "LD_LIBRARY_PATH",
                        buildList {
                            mesaLibDir?.absolutePath?.let(::add)
                            add(nativeLibDir.absolutePath)
                            add(runtimeLibDir.absolutePath)
                        },
                    ),
                )
                add(
                    CliEnvContribution.PrependPath(
                        "XDG_DATA_DIRS",
                        listOf(shareDir.absolutePath),
                    ),
                )
                fixed.forEach { (name, value) -> add(CliEnvContribution.Set(name, value)) }
            },
        )
    }
}
