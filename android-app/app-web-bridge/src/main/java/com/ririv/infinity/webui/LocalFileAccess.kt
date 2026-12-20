package com.ririv.infinity.webui

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.net.URLConnection
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 为 WebView 暴露 codex_home 内经过令牌授权的本地文件。 */
internal class LocalFileAccess(context: Context) {
    private val codexHome = context.applicationContext.filesDir.resolve("codex_home")
    private val tokens = ConcurrentHashMap<String, File>()

    fun createUrl(path: String): String {
        val file = File(path).canonicalFile
        if (!isUnderPath(file, codexHome.canonicalFile)) {
            throw IllegalArgumentException("local file path is outside codex home")
        }
        if (!file.isFile) {
            throw IllegalArgumentException("local file path is not a file")
        }
        val token = UUID.randomUUID().toString()
        tokens[token] = file
        return "https://appassets.androidplatform.net$LOCAL_FILE_ROUTE$token/${Uri.encode(file.name)}"
    }

    fun intercept(uri: Uri): WebResourceResponse? {
        if (uri.path?.startsWith(LOCAL_FILE_ROUTE) != true) return null
        val token = uri.pathSegments.getOrNull(1)
        val file = token?.let(tokens::get)
        if (file == null || !file.isFile) {
            return WebResourceResponse(
                "text/plain",
                "UTF-8",
                404,
                "Not Found",
                emptyMap(),
                ByteArrayInputStream("local file not found".toByteArray()),
            )
        }
        val mimeType = URLConnection.guessContentTypeFromName(file.name) ?: "application/octet-stream"
        return WebResourceResponse(mimeType, null, FileInputStream(file))
    }

    private fun isUnderPath(file: File, parent: File): Boolean {
        if (file == parent) return true
        val parentPath = parent.path.trimEnd(File.separatorChar) + File.separator
        return file.path.startsWith(parentPath)
    }

    private companion object {
        const val LOCAL_FILE_ROUTE = "/local-file/"
    }
}
