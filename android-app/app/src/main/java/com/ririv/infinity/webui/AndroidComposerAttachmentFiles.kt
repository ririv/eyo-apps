package com.ririv.infinity.webui

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONObject

class ComposerCameraFileProvider : FileProvider()

/** Reads only attachments returned by the system pickers. */
internal class AndroidComposerAttachmentFiles(private val context: Context) {
    class UnreadableReference : Exception()

    fun image(uri: Uri): JSONObject {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri)
        val extension = when (mime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            else -> error("Unsupported image format")
        }
        val bytes = checkNotNull(resolver.openInputStream(uri)) { "Image cannot be opened" }.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val length = input.read(buffer)
                if (length < 0) break
                require(output.size() <= MAX_IMAGE_BYTES - length) { "Image size is out of range" }
                output.write(buffer, 0, length)
            }
            output.toByteArray()
        }
        require(bytes.isNotEmpty()) { "Image is empty" }
        val name = displayName(uri) ?: "photo.$extension"
        return JSONObject().put("type", "image").put("name", name)
            .put("url", "data:$mime;base64,${Base64.encodeToString(bytes, Base64.NO_WRAP)}")
    }

    fun reference(uri: Uri): JSONObject {
        // 不能把 SAF 文档 URI 伪装成可供 Shell 读取的本地路径，也不导入副本。
        val file = try {
            val root = Environment.getExternalStorageDirectory().canonicalFile
            val id = DocumentsContract.getDocumentId(uri)
            val downloadId = if (uri.authority == DOWNLOAD_DOCUMENTS) downloadMediaId(id) else null
            val resolved = when {
                downloadId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    val mediaUri = ContentUris.withAppendedId(
                        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        downloadId,
                    )
                    indexedPath(mediaUri, root)
                }
                uri.authority == MEDIA_DOCUMENTS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    MediaStore.getMediaUri(context, uri)?.let { indexedPath(it, root) }
                else -> referencePath(uri.authority, id, root)
            }
                ?: throw UnreadableReference()
            if (!resolved.isFile || !resolved.canRead()) {
                throw UnreadableReference()
            }
            resolved
        } catch (_: IllegalArgumentException) {
            throw UnreadableReference()
        } catch (_: SecurityException) {
            throw UnreadableReference()
        } catch (_: java.io.IOException) {
            throw UnreadableReference()
        }
        return JSONObject().put("type", "file").put("name", file.name).put("path", file.path)
    }

    private fun indexedPath(uri: Uri, root: File): File? =
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            cursor.getString(0)?.let(::File)?.takeIf { it.isAbsolute }?.let { withinPrimary(it, root) }
        }

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index)?.takeIf(String::isNotBlank) else null
        }

    companion object {
        private const val MAX_IMAGE_BYTES = 10_000_000
        internal const val STORAGE_DOCUMENTS = "com.android.externalstorage.documents"
        private const val DOWNLOAD_DOCUMENTS = "com.android.providers.downloads.documents"
        private const val MEDIA_DOCUMENTS = "com.android.providers.media.documents"

        internal fun downloadMediaId(documentId: String): Long? =
            documentId.takeIf { it.startsWith("msf:") }?.removePrefix("msf:")
                ?.takeIf { id -> id.isNotEmpty() && id.all { it in '0'..'9' } }
                ?.toLongOrNull()?.takeIf { it > 0 }

        internal fun localDocumentPath(documentId: String, primary: File): File? {
            val relative = documentId.takeIf { it.startsWith("primary:") }?.removePrefix("primary:")
                ?.takeIf { it.isNotBlank() && !it.startsWith("/") } ?: return null
            return withinPrimary(File(primary, relative), primary)
        }

        internal fun referencePath(authority: String?, documentId: String, primary: File): File? {
            return when (authority) {
                STORAGE_DOCUMENTS -> localDocumentPath(documentId, primary)
                DOWNLOAD_DOCUMENTS -> documentId.takeIf { it.startsWith("raw:/") }
                    ?.removePrefix("raw:")?.let(::File)?.let { withinPrimary(it, primary) }
                else -> null
            }
        }

        private fun withinPrimary(candidate: File, primary: File): File? {
            val original = candidate.canonicalFile
            val root = primary.canonicalFile
            return original.takeIf { it != root && it.toPath().startsWith(root.toPath()) }
        }
    }
}
