package com.ririv.infinity.webui.directory

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import org.json.JSONObject

class DirectoryPickerController(
    context: Context,
    private val postMessage: (String) -> Unit
) {
    companion object {
        private const val TAG = "DirectoryPicker"
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var picker: (() -> Unit)? = null
    private data class Pending(val id: Any, val resolve: (Uri?) -> JSONObject)
    private var pending: Pending? = null

    val isAvailable: Boolean get() = picker != null

    fun setPicker(picker: (() -> Unit)?) {
        this.picker = picker
    }

    fun launch(id: Any?): String = launchSelection(id) { uri ->
        if (uri == null) JSONObject().put("path", JSONObject.NULL) else {
            takeDirectoryPermission(uri)
            JSONObject().put("path", resolveDirectoryPath(uri))
        }
    }

    fun launchSelection(id: Any?, resolve: (Uri?) -> JSONObject): String {
        if (id == null) {
            return ""
        }
        val currentPicker = picker
            ?: return createErrorResponse(id, -32000, "directory picker unavailable")

        val request = Pending(id, resolve)
        synchronized(lock) {
            if (pending != null) {
                return createErrorResponse(id, -32000, "directory picker already pending")
            }
            pending = request
        }

        mainHandler.post {
            try {
                currentPicker()
            } catch (e: Exception) {
                synchronized(lock) {
                    if (pending === request) pending = null
                }
                Log.e(TAG, "failed to launch directory picker type=${e.javaClass.simpleName}")
                postMessage(createErrorResponse(id, -32000, "failed to launch directory picker"))
            }
        }
        return ""
    }

    fun onPicked(uri: Uri?) {
        val request = synchronized(lock) {
            val current = pending
            pending = null
            current
        } ?: return
        try {
            postMessage(createResponse(request.id, request.resolve(uri)))
        } catch (e: Exception) {
            Log.e(TAG, "failed to resolve picked directory type=${e.javaClass.simpleName}")
            postMessage(createErrorResponse(request.id, -32000, e.message ?: "failed to resolve picked directory"))
        }
    }

    private fun takeDirectoryPermission(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            appContext.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (e: SecurityException) {
            Log.d(TAG, "directory uri permission is not persistable")
        }
    }

    private fun resolveDirectoryPath(uri: Uri): String {
        if (uri.authority != "com.android.externalstorage.documents") {
            throw IllegalArgumentException("only external storage folders are supported")
        }
        val documentId = DocumentsContract.getTreeDocumentId(uri)
        val parts = documentId.split(":", limit = 2)
        if (parts.isEmpty() || !parts[0].equals("primary", ignoreCase = true)) {
            throw IllegalArgumentException("only primary storage folders are supported")
        }
        if (parts.size == 1 || parts[1].isBlank()) {
            return "/storage/emulated/0"
        }
        return "/storage/emulated/0/${parts[1]}"
    }

    private fun createResponse(id: Any?, result: JSONObject = JSONObject()): String {
        if (id == null) return ""
        val response = JSONObject()
        response.put("jsonrpc", "2.0")
        response.put("id", id)
        response.put("result", result)
        return response.toString()
    }

    private fun createErrorResponse(id: Any?, code: Int, message: String): String {
        if (id == null) return ""
        val response = JSONObject()
        response.put("jsonrpc", "2.0")
        response.put("id", id)
        response.put(
            "error",
            JSONObject().apply {
                put("code", code)
                put("message", message)
            }
        )
        return response.toString()
    }
}
