package com.ririv.infinity.androiddeviceapi

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject

object SafDocuments {
    fun fromUri(context: Context, uriString: String): DocumentFile? {
        val uri = Uri.parse(uriString)
        return DocumentFile.fromTreeUri(context, uri) ?: DocumentFile.fromSingleUri(context, uri)
    }

    fun toJson(document: DocumentFile): JSONObject {
        return JSONObject()
            .put("uri", document.uri.toString())
            .put("name", document.name)
            .put("type", document.type)
            .put("directory", document.isDirectory)
            .put("file", document.isFile)
            .put("exists", document.exists())
            .put("last_modified", document.lastModified())
            .put("length", document.length())
    }
}
