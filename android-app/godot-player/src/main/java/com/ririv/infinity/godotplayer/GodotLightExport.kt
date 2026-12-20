package com.ririv.infinity.godotplayer

import java.io.File
import java.io.DataInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Packages runtime-ready Godot files without running the editor. */
object GodotLightExport {
    sealed interface Format {
        data object Source : Format
        data object Pack : Format
        class Web(val openAsset: (String) -> InputStream) : Format
    }

    suspend fun write(source: GodotPreviewSource, output: File, format: Format): File = withContext(Dispatchers.IO) {
        val extension = if (format == Format.Pack) "pck" else "zip"
        require(output.extension.lowercase() == extension) { "导出路径须以 .$extension 结尾" }
        require(!output.exists()) { "导出目标已存在：$output" }
        val parent = requireNotNull(output.absoluteFile.parentFile).toPath()
        val entries = when (source) {
            is GodotPreviewSource.Project -> projectFiles(source.directory, format, output)
            is GodotPreviewSource.Pack -> {
                require(format is Format.Web) { "项目包与源码 ZIP 必须从 Godot 源码目录导出" }
                requireGodotPack(source.file)
                emptyList()
            }
        }
        Files.createDirectories(parent)
        val staged = Files.createTempFile(parent, ".godot-export-", ".tmp")
        try {
            when (format) {
                Format.Source -> ZipOutputStream(Files.newOutputStream(staged).buffered()).use { zip ->
                    entries.forEach { (name, file) ->
                        zip.entry(name) { Files.newInputStream(file).use { it.copyTo(this) } }
                    }
                }
                Format.Pack -> GodotResourcePack.write(staged.toFile(), entries)
                is Format.Web -> when (source) {
                    is GodotPreviewSource.Pack -> writeWeb(staged, source.file.toPath(), format)
                    is GodotPreviewSource.Project -> {
                        val pack = Files.createTempFile(parent, ".godot-data-", ".pck")
                        try {
                            GodotResourcePack.write(pack.toFile(), entries)
                            writeWeb(staged, pack, format)
                        } finally {
                            Files.deleteIfExists(pack)
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            Files.move(staged, output.toPath())
            output
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    private fun projectFiles(root: File, format: Format, output: File): List<Pair<String, Path>> {
        val directory = root.toPath()
        require(Files.isRegularFile(directory.resolve("project.godot"), NOFOLLOW_LINKS)) { "项目目录缺少 project.godot" }
        return Files.walk(directory).use { files ->
            files.iterator().asSequence().filter { Files.isRegularFile(it, NOFOLLOW_LINKS) && it != output.toPath() }
                .map { directory.relativize(it).joinToString("/") to it }
                .filter { (name, _) -> includeFile(name, format == Format.Source) }
                .sortedBy { it.first }
                .toList()
        }
    }

    private fun includeFile(name: String, sourceZip: Boolean): Boolean {
        if (name.startsWith(".godot/")) {
            return !sourceZip && (name.startsWith(".godot/imported/") ||
                name in setOf(".godot/uid_cache.bin", ".godot/global_script_class_cache.cfg"))
        }
        if (name.split('/').any { it.startsWith('.') }) return false
        if (!sourceZip && name == "export_presets.cfg") return false
        return name.substringAfterLast('.').lowercase() !in setOf("apk", "pck", "zip", "keystore", "jks", "p12", "pem", "key")
    }

    private fun requireGodotPack(pack: File) {
        require(pack.length() >= 4 && DataInputStream(pack.inputStream()).use { it.readInt() == 0x47445043 }) {
            "请选择已使用 Godot Web 预设生成的 .pck 项目包"
        }
    }

    private fun writeWeb(output: Path, pack: Path, format: Format.Web) {
        val pending = mutableSetOf("godot.html", "godot.js", "godot.wasm", "godot.audio.worklet.js", "godot.audio.position.worklet.js")
        ZipOutputStream(Files.newOutputStream(output).buffered()).use { zip ->
            var page: String? = null
            val sizes = mutableMapOf("game.pck" to Files.size(pack))
            ZipInputStream(format.openAsset("godot-web-template.zip").buffered()).use { template ->
                while (true) {
                    val entry = template.nextEntry ?: break
                    if (!pending.remove(entry.name)) continue
                    if (entry.name == "godot.html") page = template.readBytes().toString(Charsets.UTF_8)
                    else zip.entry(entry.name) { sizes[entry.name] = template.copyTo(this) }
                }
            }
            check(pending.isEmpty()) { "Godot Web 模板缺少 ${pending.joinToString()}" }
            zip.entry("index.html") { write(createWebPage(checkNotNull(page), sizes).encodeToByteArray()) }
            zip.entry("game.pck") { Files.newInputStream(pack).use { it.copyTo(this) } }
            for (notice in listOf("godot-license.txt", "godot-copyright.txt")) {
                zip.entry(notice) { format.openAsset(notice).use { it.copyTo(this) } }
            }
        }
    }

    private inline fun ZipOutputStream.entry(name: String, write: ZipOutputStream.() -> Unit) {
        putNextEntry(ZipEntry(name))
        write()
        closeEntry()
    }

    private fun createWebPage(template: String, sizes: Map<String, Long>): String {
        // 与官方 export_plugin.cpp 的占位符一致；不替换 HTML 启动流程。
        val fileSizes = sizes.entries.joinToString(prefix = "{", postfix = "}") { "\"${it.key}\":${it.value}" }
        val values = mapOf(
            "GODOT_CONFIG" to """{"executable":"godot","mainPack":"game.pck","canvasResizePolicy":2,"fileSizes":$fileSizes}""",
            "GODOT_PROJECT_NAME" to "Godot",
            "GODOT_HEAD_INCLUDE" to "<link rel=\"license\" href=\"godot-license.txt\">",
            "GODOT_SPLASH_COLOR" to "#121212",
            "GODOT_SPLASH_CLASSES" to "show-image--false",
            "GODOT_SPLASH" to "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7",
            "GODOT_THREADS_ENABLED" to "false",
            "GODOT_URL" to "godot.js",
        )
        val placeholders = Regex("\\\u0024(GODOT_[A-Z_]+)")
        return placeholders.replace(template) { values.getValue(it.groupValues[1]) }
    }
}
