package com.ririv.infinity.nativecli.runtime

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveProcessorTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `zip 条目不能越出目标目录`() {
        val archive = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry("../escape"))
                zip.write("bad".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()

        assertThrows(IllegalStateException::class.java) {
            ZipArchiveProcessor().extract(
                ByteArrayInputStream(archive),
                temporaryFolder.newFolder("zip-target"),
            )
        }
    }

    @Test
    fun `tar 符号链接不能越出目标目录`() {
        val archive = ByteArrayOutputStream().also { bytes ->
            TarArchiveOutputStream(bytes).use { tar ->
                val entry = TarArchiveEntry("link", TarArchiveEntry.LF_SYMLINK).apply {
                    linkName = "../escape"
                }
                tar.putArchiveEntry(entry)
                tar.closeArchiveEntry()
            }
        }.toByteArray()

        assertThrows(IllegalArgumentException::class.java) {
            TarArchiveProcessor().extract(
                ByteArrayInputStream(archive),
                temporaryFolder.newFolder("tar-target"),
            )
        }
    }
}
