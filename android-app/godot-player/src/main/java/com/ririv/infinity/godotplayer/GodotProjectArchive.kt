package com.ririv.infinity.godotplayer

import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Packages a source tree or stages an already prepared Godot resource pack. */
object GodotProjectArchive {
    suspend fun write(
        session: File,
        source: GodotPreviewSource,
        include: (Path) -> Boolean = { true },
    ): File =
        when (source) {
            is GodotPreviewSource.Project -> session.resolve("project.zip").also { zipProject(source.directory, it, include) }
            is GodotPreviewSource.Pack -> session.resolve("project.pck").also {
                Files.copy(source.file.toPath(), it.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }

    private suspend fun zipProject(directory: File, destination: File, include: (Path) -> Boolean) {
        val scope = currentCoroutineContext()
        val root = directory.canonicalFile.toPath()
        require(!destination.canonicalFile.toPath().startsWith(root)) { "项目目录不能包含 Godot 打包缓存" }
        require(Files.isRegularFile(root.resolve("project.godot"))) { "项目目录缺少 project.godot" }
        // Android 运行模板从资源包加载项目，保持源码和导入产物的相对路径。
        ZipOutputStream(destination.outputStream().buffered()).use { zip ->
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    scope.ensureActive()
                    return if (dir.fileName?.toString() == ".git") FileVisitResult.SKIP_SUBTREE
                    else FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    scope.ensureActive()
                    if (file.fileName.toString() == ".git" || !include(root.relativize(file))) return FileVisitResult.CONTINUE
                    require(attrs.isRegularFile) { "Godot 只打包普通文件：${root.relativize(file)}" }
                    zip.putNextEntry(ZipEntry(root.relativize(file).toString()))
                    Files.copy(file, zip)
                    zip.closeEntry()
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }
}
