package com.ririv.infinity.webui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class AndroidComposerAttachmentFilesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val root = File("/storage/emulated/0")
    private val storage = "com.android.externalstorage.documents"
    private val downloads = "com.android.providers.downloads.documents"

    @Test
    fun `主存储和 Downloads 的原始文件保留路径`() {
        assertEquals(File(root, "Documents/report.pdf"), path(storage, "primary:Documents/report.pdf"))
        assertEquals(File(root, "Download/a.txt"), path(downloads, "raw:${root.path}/Download/a.txt"))
    }

    @Test
    fun `云端 URI 或不属于主存储的文档不会被伪装成本地路径`() {
        assertNull(path("example.provider", "primary:report.pdf"))
        assertNull(path(downloads, "msf:42"))
        assertNull(path(storage, "1234-5678:report.pdf"))
        assertNull(path(storage, "primary:../other/private.pdf"))
        assertNull(path(downloads, "raw:${root.path}x/file"))
    }

    @Test
    fun `Downloads 索引文件使用媒体 ID 查询原件，不把目录或数字猜成路径`() {
        assertEquals(42L, AndroidComposerAttachmentFiles.downloadMediaId("msf:42"))
        assertNull(AndroidComposerAttachmentFiles.downloadMediaId("msd:42"))
        assertNull(AndroidComposerAttachmentFiles.downloadMediaId("msf:42/other"))
        assertNull(AndroidComposerAttachmentFiles.downloadMediaId("42"))
    }

    @Test
    fun `系统文档原始路径解析保留 Unicode 文件名且不穿越主存储边界`() {
        val primary = temp.newFolder("primary")
        val original = File(primary, "学习 笔记.pdf").apply { writeText("sample") }
        val insideLink = File(primary, "in.pdf")
        val outsideLink = File(primary, "out.pdf")
        Files.createSymbolicLink(insideLink.toPath(), original.toPath())
        Files.createSymbolicLink(outsideLink.toPath(), temp.newFile("outside.pdf").toPath())

        assertEquals(
            original.canonicalFile,
            AndroidComposerAttachmentFiles.referencePath(storage, "primary:学习 笔记.pdf", primary),
        )
        assertEquals(
            original.canonicalFile,
            AndroidComposerAttachmentFiles.referencePath(storage, "primary:in.pdf", primary),
        )
        assertNull(AndroidComposerAttachmentFiles.referencePath(storage, "primary:out.pdf", primary))
        assertNull(AndroidComposerAttachmentFiles.referencePath(downloads, "raw:${outsideLink.path}", primary))
    }

    private fun path(authority: String, id: String) =
        AndroidComposerAttachmentFiles.referencePath(authority, id, root)
}
