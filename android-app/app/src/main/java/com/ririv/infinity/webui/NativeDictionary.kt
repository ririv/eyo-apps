package com.ririv.infinity.webui

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class NativeDictionary(context: Context) {
    private val cache = File(context.cacheDir, "dictionary-indexes")
    private val preferences = context.getSharedPreferences("dictionary_library", Context.MODE_PRIVATE)

    init { System.loadLibrary("dictionary_host") }

    private external fun call(root: String, request: String): String?

    fun setLibrary(uri: Uri?): JSONObject {
        if (uri == null) return JSONObject().put("type", "cancelled")
        val directory = try {
            val root = Environment.getExternalStorageDirectory().canonicalFile
            if (uri.authority == AndroidComposerAttachmentFiles.STORAGE_DOCUMENTS) {
                AndroidComposerAttachmentFiles.localDocumentPath(DocumentsContract.getTreeDocumentId(uri), root)
            } else null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        }
        if (directory == null || !directory.isDirectory || !directory.canRead() || !directory.canExecute()) {
            return JSONObject().put("type", "invalidSelection")
        }
        preferences.edit().putString("directory", directory.path).apply()
        return JSONObject().put("type", "selected")
    }

    suspend fun request(params: JSONObject?, id: Any?): String {
        if (id == null) return ""
        val request = params ?: return createErrorResponse(id, -32602, "Invalid dictionary request")
        if (request.optString("type") !in setOf("list", "lookup", "match", "search")) {
            return createErrorResponse(id, -32602, "Invalid dictionary request")
        }
        // 只有原生目录选择器能设置文件路径，WebView 请求不能指定源目录。
        request.put("directory", preferences.getString("directory", null) ?: JSONObject.NULL)
        return try {
            withContext(Dispatchers.IO) {
                createResponse(id, JSONObject(checkNotNull(call(cache.path, request.toString()))))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            createResponse(id, JSONObject().put("type", "failed"))
        }
    }
}
