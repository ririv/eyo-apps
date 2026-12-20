package com.ririv.infinity.webui

import java.io.ByteArrayInputStream
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class BundledSkillInstallerTest {
    private val frontendFiles = mapOf(
        "frontend-skills/chat-rendering/SKILL.md" to "chat rendering instructions".toByteArray(),
        "frontend-skills/chat-rendering/SKILL.zh-CN.md" to "聊天渲染中文说明".toByteArray(),
        "frontend-skills/chat-rendering/agents/openai.yaml" to "interface: {}".toByteArray(),
    )

    private val platformSkillNames = listOf("ssh-execution", "accessibility-tree", "remote-graphics")
    private val platformFiles = (platformSkillNames + "godot").flatMap { skill ->
        listOf(
            "platform-skills/$skill/SKILL.md" to "---\nname: $skill\n---\n".toByteArray(),
            "platform-skills/$skill/SKILL.zh-CN.md" to "中文说明：$skill".toByteArray(),
        )
    }.toMap()
    private val bundledFiles = frontendFiles + platformFiles

    private fun listAssets(path: String) = bundledFiles.keys
        .filter { it.startsWith("$path/") }
        .map { it.removePrefix("$path/").substringBefore('/') }.distinct()

    @Test
    fun `安装应用内置的 skills`() {
        val codexHome = Files.createTempDirectory("bundled-skill-test").toFile()
        BundledSkillInstaller.install(codexHome, false, ::listAssets) { assetPath ->
            ByteArrayInputStream(bundledFiles.getValue(assetPath))
        }

        frontendFiles.forEach { (path, content) ->
            assertArrayEquals(content, codexHome.resolve("skills/$path").readBytes())
        }
        platformFiles.filterKeys { !it.startsWith("platform-skills/godot/") }.forEach { (path, content) ->
            assertArrayEquals(content, codexHome.resolve("skills/$path").readBytes())
        }
        assertFalse(codexHome.resolve("skills/platform-skills/godot").exists())
    }

    @Test
    fun `更新移除退役的前端技能而不跟随链接或修改个人技能`() {
        val codexHome = Files.createTempDirectory("frontend-skill-update-test").toFile()
        val skills = codexHome.resolve("skills")
        val frontend = skills.resolve("frontend-skills")
        BundledSkillInstaller.install(codexHome, false, ::listAssets) { path ->
            ByteArrayInputStream(frontendFiles[path] ?: "platform".toByteArray())
        }
        val user = skills.resolve("ssh-execution").apply { mkdir() }
        val userSource = user.resolve("SKILL.md").apply { writeText("personal") }
        val oldChatCharts = frontend.resolve("chat-charts").apply { mkdir() }
        oldChatCharts.resolve("SKILL.md").writeText("old")
        Files.createSymbolicLink(frontend.resolve("removed-link").toPath(), user.toPath())
        val fileToRelink = frontend.resolve("chat-rendering/SKILL.md").toPath()
        Files.delete(fileToRelink)
        Files.createSymbolicLink(fileToRelink, userSource.toPath())
        BundledSkillInstaller.install(codexHome, false, ::listAssets) { path ->
            ByteArrayInputStream(frontendFiles[path] ?: "platform".toByteArray())
        }
        assertFalse(oldChatCharts.exists())
        assertFalse(Files.isSymbolicLink(frontend.resolve("removed-link").toPath()))
        assertFalse(Files.isSymbolicLink(fileToRelink))
        assertArrayEquals("personal".toByteArray(), userSource.readBytes())
        assertArrayEquals(frontendFiles.getValue("frontend-skills/chat-rendering/SKILL.md"),
            frontend.resolve("chat-rendering/SKILL.md").readBytes())
    }

    @Test
    fun `已有同名个人目录时不覆盖也不清理`() {
        val codexHome = Files.createTempDirectory("frontend-skill-collision-test").toFile()
        val existing = codexHome.resolve("skills/frontend-skills").apply { mkdirs() }
        val userSkill = existing.resolve("SKILL.md").apply { writeText("user content") }
        assertThrows(IllegalStateException::class.java) {
            BundledSkillInstaller.install(codexHome, false, ::listAssets) {
                throw AssertionError("冲突时不应开始安装")
            }
        }
        assertArrayEquals(arrayOf("SKILL.md"), existing.list())
        assertArrayEquals("user content".toByteArray(), userSkill.readBytes())
    }

    @Test
    fun `按播放器预览能力安装或移除 Godot skill`() {
        val codexHome = Files.createTempDirectory("bundled-godot-skill-test").toFile()
        BundledSkillInstaller.install(codexHome, true, ::listAssets) { assetPath ->
            ByteArrayInputStream(bundledFiles.getValue(assetPath))
        }
        val godot = "platform-skills/godot"
        for (fileName in listOf("SKILL.md", "SKILL.zh-CN.md")) {
            val path = "$godot/$fileName"
            assertArrayEquals(bundledFiles.getValue(path), codexHome.resolve("skills/$path").readBytes())
        }
        BundledSkillInstaller.install(codexHome, false, ::listAssets) { assetPath ->
            ByteArrayInputStream(bundledFiles.getValue(assetPath))
        }
        assertFalse(codexHome.resolve("skills/$godot").exists())
    }

    @Test
    fun `应用升级时覆盖应用拥有的 skill`() {
        val codexHome = Files.createTempDirectory("bundled-skill-update-test").toFile()
        BundledSkillInstaller.install(codexHome, false, ::listAssets) { assetPath ->
            ByteArrayInputStream(bundledFiles.getValue(assetPath))
        }
        val target = codexHome.resolve("skills/platform-skills/ssh-execution/SKILL.md")
        target.writeText("old")
        val expected = "new".toByteArray()

        BundledSkillInstaller.install(codexHome, false, ::listAssets) { assetPath ->
            if (assetPath == "platform-skills/ssh-execution/SKILL.md") {
                ByteArrayInputStream(expected)
            } else {
                ByteArrayInputStream(bundledFiles.getValue(assetPath))
            }
        }

        assertArrayEquals(expected, target.readBytes())
    }
}
