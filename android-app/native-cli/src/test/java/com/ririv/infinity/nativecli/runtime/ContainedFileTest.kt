package com.ririv.infinity.nativecli.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ContainedFileTest {
    @Test
    fun `允许最终节点链接到受控根目录外的 native 文件`() {
        val sandbox = Files.createTempDirectory("contained-file-test").toFile()
        try {
            val root = sandbox.resolve("root").apply { mkdirs() }
            val native = sandbox.resolve("libnative.so").apply { writeText("native") }
            val link = root.resolve("runtime/libnative.so")
            requireNotNull(link.parentFile).mkdirs()
            Files.createSymbolicLink(link.toPath(), native.toPath())

            assertEquals(
                File(requireNotNull(link.parentFile).canonicalFile, link.name),
                containedFile(root, "runtime/libnative.so"),
            )
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun `拒绝通过父目录符号链接越出根目录`() {
        val sandbox = Files.createTempDirectory("contained-file-test").toFile()
        try {
            val root = sandbox.resolve("root").apply { mkdirs() }
            val outside = sandbox.resolve("outside").apply { mkdirs() }
            Files.createSymbolicLink(root.resolve("escape").toPath(), outside.toPath())

            assertThrows(IllegalStateException::class.java) {
                containedFile(root, "escape/file")
            }
        } finally {
            sandbox.deleteRecursively()
        }
    }
}
