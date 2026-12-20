package com.ririv.infinity.ghosttywayland

import android.content.Context
import android.os.Build
import com.ririv.infinity.nativecli.runtime.RuntimeExtractor
import com.ririv.infinity.nativecli.runtime.RuntimeFingerprint
import com.ririv.infinity.nativecli.runtime.TarArchiveProcessor
import java.io.File
import java.util.UUID

object GhosttyWaylandRuntime {
    private const val RUNTIME_ID = "ghostty-wayland"
    private const val MESA_RUNTIME_ID = "ghostty-wayland-mesa"
    private const val SUPPORTED_ABI = "arm64-v8a"
    private const val GHOSTTY_ALIAS = "ghostty"
    private const val PACKAGED_EXECUTABLE_FILE_NAME = "libghostty_exec.so"
    private const val FONTCONFIG_VERSION = "android-system-fonts-v1"
    private const val GLIB_RUNTIME_DIR_NAME = "glib-runtime"
    private const val GHOSTTY_CONFIG_VERSION = "android-default-config-v2"
    private const val GLIB_SCHEMA_ASSET_PATH =
        "ghostty/arm64-v8a/glib/share/glib-2.0/schemas/gschemas.compiled"
    private const val GLIB_SCHEMA_VERSION_ASSET_PATH =
        "ghostty/arm64-v8a/glib/share/glib-2.0/schemas/gschemas.compiled.version"
    private const val GLIB_RUNTIME_LAYOUT_VERSION = "android-glib-runtime-v2"

    private fun getSelectedAbi(): String {
        for (abi in Build.SUPPORTED_ABIS) {
            if (abi == SUPPORTED_ABI) return abi
        }
        error(
            "Unsupported ABI: ${Build.SUPPORTED_ABIS.joinToString()}. " +
                "Only $SUPPORTED_ABI assets are provided.",
        )
    }

    private fun createExtractor(context: Context): RuntimeExtractor {
        return RuntimeExtractor(
            context = context,
            runtimeId = RUNTIME_ID,
            version = BuildConfig.GHOSTTY_RUNTIME_VERSION,
            assetPath = BuildConfig.GHOSTTY_RUNTIME_ASSET_PATH,
            abi = getSelectedAbi(),
            fingerprint = RuntimeFingerprint.AssetValue("${BuildConfig.GHOSTTY_RUNTIME_ASSET_PATH}.version"),
            processor = TarArchiveProcessor(),
        )
    }

    private fun createMesaExtractor(context: Context): RuntimeExtractor {
        return RuntimeExtractor(
            context = context,
            runtimeId = MESA_RUNTIME_ID,
            version = BuildConfig.GHOSTTY_MESA_RUNTIME_VERSION,
            assetPath = BuildConfig.GHOSTTY_MESA_RUNTIME_ASSET_PATH,
            abi = getSelectedAbi(),
            fingerprint = RuntimeFingerprint.AssetValue("${BuildConfig.GHOSTTY_MESA_RUNTIME_ASSET_PATH}.version"),
            processor = TarArchiveProcessor(),
        )
    }

    fun getRuntimeDir(context: Context): File = createExtractor(context).getRuntimeDir()

    fun extractIfNeeded(context: Context): File = createExtractor(context).extractIfNeeded()

    fun getMesaRuntimeDir(context: Context): File = createMesaExtractor(context).getRuntimeDir()

    fun extractMesaIfNeeded(context: Context): File = createMesaExtractor(context).extractIfNeeded()

    fun getPackagedExecutable(context: Context): File {
        return File(context.applicationInfo.nativeLibraryDir, PACKAGED_EXECUTABLE_FILE_NAME)
    }

    fun getExecutable(context: Context): File {
        return File(context.filesDir, "bin/$GHOSTTY_ALIAS")
    }

    fun prepareGhosttyConfig(context: Context): File {
        val configDir = File(context.filesDir, ".config/ghostty")
        val configFile = File(configDir, "config.ghostty")
        val versionFile = File(configDir, "version.txt")
        val configText =
            buildString {
                appendLine("gtk-single-instance=false")
                appendLine("async-backend=epoll")
            }

        if (
            versionFile.exists() &&
            versionFile.readText() == GHOSTTY_CONFIG_VERSION &&
            configFile.exists() &&
            configFile.readText() == configText
        ) {
            return configFile
        }

        configDir.mkdirs()
        configFile.writeText(configText)
        versionFile.writeText(GHOSTTY_CONFIG_VERSION)
        return configFile
    }

    fun prepareGlibRuntimeRoot(context: Context): File {
        val root = File(context.filesDir, GLIB_RUNTIME_DIR_NAME)
        val versionFile = File(root, "version.txt")
        val schemaDir = File(root, "share/glib-2.0/schemas")
        val compiledSchemaFile = File(schemaDir, "gschemas.compiled")
        val dbusDir = File(root, "var/lib/dbus")
        val machineIdFile = File(dbusDir, "machine-id")
        val expectedMachineId = "${stableMachineId(context)}\n"
        val assetVersion =
            "${readAssetText(context, GLIB_SCHEMA_VERSION_ASSET_PATH).trim()}-$GLIB_RUNTIME_LAYOUT_VERSION"

        if (
            versionFile.exists() &&
            versionFile.readText() == assetVersion &&
            compiledSchemaFile.isFile &&
            machineIdFile.isFile &&
            machineIdFile.readText() == expectedMachineId
        ) {
            return root
        }

        if (root.exists()) {
            root.deleteRecursively()
        }
        schemaDir.mkdirs()
        dbusDir.mkdirs()
        context.assets.open(GLIB_SCHEMA_ASSET_PATH).use { input ->
            compiledSchemaFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        machineIdFile.writeText(expectedMachineId)
        versionFile.writeText(assetVersion)
        return root
    }

    fun prepareFontconfigRoot(
        context: Context,
        runtimeDir: File,
    ): File {
        val root = File(context.filesDir, "fontconfig")
        val versionFile = File(root, "version.txt")
        val cacheDir = File(context.cacheDir, "fontconfig")
        val runtimeFontsDir = File(runtimeDir, "share/fonts")
        val fontDirs =
            buildList {
                if (runtimeFontsDir.isDirectory) {
                    add(runtimeFontsDir.absolutePath)
                }
                add("/system/fonts")
                add("/system_ext/fonts")
                add("/product/fonts")
                add("/vendor/fonts")
            }.distinct()

        val configXml =
            buildString {
                appendLine("<?xml version=\"1.0\"?>")
                appendLine("<fontconfig>")
                for (dir in fontDirs) {
                    appendLine("  <dir>$dir</dir>")
                }
                appendLine("  <cachedir>${cacheDir.absolutePath}</cachedir>")
                appendLine("</fontconfig>")
            }

        val fontsConf = File(root, "fonts.conf")
        if (
            versionFile.exists() &&
            versionFile.readText() == FONTCONFIG_VERSION &&
            fontsConf.exists() &&
            fontsConf.readText() == configXml
        ) {
            return root
        }

        if (root.exists()) {
            root.deleteRecursively()
        }
        root.mkdirs()
        cacheDir.mkdirs()
        fontsConf.writeText(configXml)
        versionFile.writeText(FONTCONFIG_VERSION)
        return root
    }

    private fun readAssetText(context: Context, assetPath: String): String {
        return context.assets.open(assetPath).bufferedReader().use { it.readText() }
    }

    private fun stableMachineId(context: Context): String {
        return UUID.nameUUIDFromBytes(context.packageName.toByteArray())
            .toString()
            .replace("-", "")
    }
}
