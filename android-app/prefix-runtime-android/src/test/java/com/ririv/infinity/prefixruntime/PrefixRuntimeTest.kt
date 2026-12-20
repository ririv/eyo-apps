package com.ririv.infinity.prefixruntime

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class PrefixRuntimeTest {
    @Test
    fun `独立组件保留相对链接且在校验通过后安装`() {
        val output = ByteArrayOutputStream()
        TarArchiveOutputStream(output).use { tar ->
            val manifest = manifestJson().encodeToByteArray()
            tar.putArchiveEntry(TarArchiveEntry("prefix-runtime.json").apply { size = manifest.size.toLong() })
            tar.write(manifest)
            tar.closeArchiveEntry()
            tar.putArchiveEntry(TarArchiveEntry("prefix/bin/chrome").apply { mode = 0b111_101_101 })
            tar.closeArchiveEntry()
            tar.putArchiveEntry(TarArchiveEntry("prefix/bin/chromium-x11", TarConstants.LF_SYMLINK).apply {
                linkName = "chrome"
            })
            tar.closeArchiveEntry()
        }
        val archive = output.toByteArray()
        val sha256 = MessageDigest.getInstance("SHA-256").digest(archive).joinToString("") { "%02x".format(it) }
        val root = createTempDirectory("prefix-component-").toFile()
        try {
            assertThrows(IllegalArgumentException::class.java) {
                PrefixRuntimeInstaller.installComponent(
                    ByteArrayInputStream(archive), "0".repeat(64), root, "bin/chromium-x11",
                )
            }
            assertTrue(root.list().orEmpty().isEmpty())
            val prefix = PrefixRuntimeInstaller.installComponent(
                ByteArrayInputStream(archive), sha256, root, "bin/chromium-x11",
            )
            assertTrue(Files.isSymbolicLink(prefix.resolve("bin/chromium-x11").toPath()))
            assertTrue(prefix.resolve("bin/chromium-x11").canExecute())
            assertTrue(!prefix.resolve("bin/exec-server").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `解析强类型环境并相对实际 prefix 应用`() {
        val manifest = PrefixRuntimeManifest.parse(manifestJson())
        val environment = mutableMapOf("PATH" to "/system/bin")
        val prefix = createTempDirectory("prefix-runtime-").toFile()

        manifest.applyEnvironment(prefix, environment)

        assertEquals(prefix.canonicalPath, environment["PREFIX"])
        assertEquals(
            listOf(prefix.resolve("bin").canonicalPath, "/system/bin").joinToString(File.pathSeparator),
            environment["PATH"],
        )
        assertEquals(prefix.resolve("lib").canonicalPath, environment["LD_LIBRARY_PATH"])
    }

    @Test
    fun `校验身份后原子安装 prefix 并补入 Provider exec server`() {
        val archive = archive(
            mapOf(
                "prefix-runtime.json" to manifestJson().encodeToByteArray(),
                "prefix/bin/python3" to "python".encodeToByteArray(),
            ),
        )
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(archive)
            .joinToString("") { byte -> "%02x".format(byte) }
        val root = createTempDirectory("prefix-runtime-install-").toFile()

        val installed = PrefixRuntimeInstaller.install(
            ByteArrayInputStream(archive),
            sha256,
            root,
            File("/bin/sh"),
        )

        assertEquals(sha256, installed.identity)
        assertEquals("python", installed.prefix.resolve("bin/python3").readText())
        assertTrue(installed.prefix.resolve("bin/exec-server").canExecute())
    }

    @Test
    fun `接受构建器显式写入的 prefix 根目录条目`() {
        val archive = archiveWithPrefixDirectory(
            mapOf(
                "prefix-runtime.json" to manifestJson().encodeToByteArray(),
                "prefix/bin/python3" to "python".encodeToByteArray(),
            ),
        )
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(archive)
            .joinToString("") { byte -> "%02x".format(byte) }
        val root = createTempDirectory("prefix-runtime-directory-entry-").toFile()

        val installed = PrefixRuntimeInstaller.install(
            ByteArrayInputStream(archive),
            sha256,
            root,
            File("/bin/sh"),
        )

        assertEquals("python", installed.prefix.resolve("bin/python3").readText())
    }

    @Test
    fun `Provider 更新后刷新已安装 prefix 的进程适配器链接`() {
        val archive = archive(
            mapOf(
                "prefix-runtime.json" to manifestJson().encodeToByteArray(),
                "prefix/bin/python3" to "python".encodeToByteArray(),
            ),
        )
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(archive)
            .joinToString("") { byte -> "%02x".format(byte) }
        val root = createTempDirectory("prefix-runtime-provider-update-").toFile()
        val firstAdapter = root.resolve("provider-v1").also {
            it.writeText("v1")
            it.setExecutable(true)
        }
        PrefixRuntimeInstaller.install(ByteArrayInputStream(archive), sha256, root, firstAdapter)
        val secondAdapter = root.resolve("provider-v2").also {
            it.writeText("v2")
            it.setExecutable(true)
        }

        val installed = PrefixRuntimeInstaller.install(
            ByteArrayInputStream(archive),
            sha256,
            root,
            secondAdapter,
        )

        assertEquals(
            secondAdapter.toPath(),
            Files.readSymbolicLink(installed.prefix.resolve("bin/exec-server").toPath()),
        )
    }

    @Test
    fun `拒绝越出安装根的 archive 条目`() {
        val archive = archive(
            mapOf(
                "prefix-runtime.json" to manifestJson().encodeToByteArray(),
                "prefix/../outside" to "invalid".encodeToByteArray(),
            ),
        )
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(archive)
            .joinToString("") { byte -> "%02x".format(byte) }
        val root = createTempDirectory("prefix-runtime-unsafe-").toFile()

        assertThrows(IllegalArgumentException::class.java) {
            PrefixRuntimeInstaller.install(
                ByteArrayInputStream(archive),
                sha256,
                root,
                File("/bin/sh"),
            )
        }
        assertTrue(!root.resolve("outside").exists())
    }

    @Test
    fun `拒绝改变固定进程适配协议的 manifest`() {
        val invalid = manifestJson().replace("metadata.threadId", "thread")
        assertThrows(IllegalArgumentException::class.java) {
            PrefixRuntimeManifest.parse(invalid)
        }
    }

    private fun archive(files: Map<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        TarArchiveOutputStream(output).use { tar ->
            files.forEach { (name, content) ->
                val entry = TarArchiveEntry(name).also {
                    it.size = content.size.toLong()
                    it.mode = if (name.endsWith("python3")) 0b111_101_101 else 0b110_100_100
                }
                tar.putArchiveEntry(entry)
                tar.write(content)
                tar.closeArchiveEntry()
            }
        }
        return output.toByteArray()
    }

    private fun archiveWithPrefixDirectory(files: Map<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        TarArchiveOutputStream(output).use { tar ->
            tar.putArchiveEntry(TarArchiveEntry("prefix/"))
            tar.closeArchiveEntry()
            files.forEach { (name, content) ->
                val entry = TarArchiveEntry(name).also {
                    it.size = content.size.toLong()
                    it.mode = if (name.endsWith("python3")) 0b111_101_101 else 0b110_100_100
                }
                tar.putArchiveEntry(entry)
                tar.write(content)
                tar.closeArchiveEntry()
            }
        }
        return output.toByteArray()
    }

    private fun manifestJson(): String =
        """
        {
          "schema_version": 1,
          "layout": "prefix",
          "target": {"os": "android", "arch": "aarch64"},
          "roots": {"prefix": "prefix"},
          "packages": [],
          "commands": {},
          "environment": {
            "required": [],
            "fixed": {},
            "defaults": {},
            "paths": {"PREFIX": {"prefix": "."}},
            "prepend_paths": {
              "PATH": [{"prefix": "bin"}],
              "LD_LIBRARY_PATH": [{"prefix": "lib"}],
              "XDG_DATA_DIRS": [{"prefix": "share"}]
            }
          },
          "process_adapter": {
            "required_component": "exec-server",
            "provided_by": "provider",
            "executable": "bin/exec-server",
            "arguments": ["--listen", "stdio"],
            "transport": "stdio",
            "process_start_method": "process/start",
            "thread_id_field": "metadata.threadId",
            "wayland_fd_environment": "WAYLAND_SOCKET"
          }
        }
        """.trimIndent()
}
