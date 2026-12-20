package com.ririv.infinity.webui

import android.content.Context
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption.CREATE_NEW

/** Installs the app-owned Codex skills before the engine discovers its runtime configuration. */
internal object BundledSkillInstaller {
    private const val PLATFORM_ROOT = "platform-skills"
    private const val FRONTEND_ROOT = "frontend-skills"
    private const val OWNER_FILE = ".bundled-skill-owner"
    private val platformSkills = listOf("ssh-execution", "accessibility-tree", "remote-graphics")

    fun install(
        context: Context,
        codexHome: File,
        godotPreviewAvailable: Boolean,
    ) {
        install(
            codexHome, godotPreviewAvailable,
            listAssets = { path -> checkNotNull(context.assets.list(path)).toList() },
            openAsset = context.assets::open,
        )
    }

    internal fun install(
        codexHome: File,
        godotPreviewAvailable: Boolean,
        listAssets: (String) -> List<String>,
        openAsset: (String) -> InputStream,
    ) {
        val skills = codexHome.resolve("skills")
        check(!Files.isSymbolicLink(skills.toPath())) { "技能目录不可为符号链接：$skills" }
        val frontendTarget = skills.resolve(FRONTEND_ROOT)
        val platformTarget = skills.resolve(PLATFORM_ROOT)
        val packages = listAssets(FRONTEND_ROOT)
        check(packages.isNotEmpty()) { "Missing bundled Web skills: $FRONTEND_ROOT" }
        val enabledPlatformSkills = if (godotPreviewAvailable) platformSkills + "godot" else platformSkills
        ensureOwnedRoot(frontendTarget, FRONTEND_ROOT)
        ensureOwnedRoot(platformTarget, PLATFORM_ROOT)

        fun syncTree(assetPath: String, target: File, children: List<String>, root: File) {
            val path = target.toPath()
            if (Files.isSymbolicLink(path)) Files.delete(path)
            if (children.isEmpty()) {
                if (Files.isDirectory(path, NOFOLLOW_LINKS)) removeOwnedEntry(target)
                installFile(target, assetPath, openAsset)
            } else {
                if (Files.isRegularFile(path, NOFOLLOW_LINKS)) Files.delete(path)
                Files.createDirectories(path)
                val expected = children.toSet()
                children.forEach { name ->
                    val source = "$assetPath/$name"
                    syncTree(source, target.resolve(name), listAssets(source), root)
                }
                // 仅对该包私有子树做镜像，不触碰同级的宿主和用户技能。
                Files.newDirectoryStream(path).use { entries ->
                    for (entry in entries) {
                        val name = entry.fileName.toString()
                        if (name in expected || (target == root && name == OWNER_FILE)) continue
                        removeOwnedEntry(entry.toFile())
                    }
                }
            }
        }
        // 两组内置技能各有独立的所有权目录，不占用用户的同名技能目录。
        syncTree(FRONTEND_ROOT, frontendTarget, packages, frontendTarget)
        syncTree(PLATFORM_ROOT, platformTarget, enabledPlatformSkills, platformTarget)
    }

    private fun ensureOwnedRoot(root: File, source: String) {
        val path = root.toPath()
        val marker = path.resolve(OWNER_FILE)
        val owner = "application:$source:v1".toByteArray()
        if (Files.exists(path, NOFOLLOW_LINKS)) {
            check(Files.isDirectory(path, NOFOLLOW_LINKS) && Files.isRegularFile(marker, NOFOLLOW_LINKS)
                && Files.readAllBytes(marker).contentEquals(owner)) {
                "内置技能目录名称冲突：$root 不属于应用，未修改该目录"
            }
        } else {
            Files.createDirectories(path.parent)
            Files.createDirectory(path)
            Files.write(marker, owner, CREATE_NEW)
        }
    }

    private fun removeOwnedEntry(entry: File) {
        val path = entry.toPath()
        if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
            Files.newDirectoryStream(path).use { children ->
                children.forEach { removeOwnedEntry(it.toFile()) }
            }
        }
        Files.delete(path)
    }

    private fun installFile(target: File, assetPath: String, openAsset: (String) -> InputStream) {
        val content = openAsset(assetPath).use(InputStream::readBytes)
        if (target.isFile && target.readBytes().contentEquals(content)) return

        val parent = requireNotNull(target.parentFile)
        check(parent.mkdirs() || parent.isDirectory) {
            "Unable to create bundled Skill directory: $parent"
        }
        val temporary = Files.createTempFile(parent.toPath(), ".skill-", ".tmp")
        try {
            Files.write(temporary, content)
            Files.move(temporary, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}
