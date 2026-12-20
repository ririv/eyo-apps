package com.ririv.infinity.androiddeviceapi

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import org.json.JSONObject

class StorageActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )
        try {
            startActivityForResult(target, REQUEST_OPEN_TREE)
        } catch (_: ActivityNotFoundException) {
            finishWithError("No activity can handle document tree selection")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_OPEN_TREE) return
        if (resultCode != RESULT_OK || data?.data == null) {
            finishWithPayload(JSONObject().put("code", resultCode).put("cancelled", true).toString())
            return
        }
        val uri = data.data ?: return finishWithError("Document tree uri is missing")
        takePersistablePermission(data, uri)
        finishWithPayload(JSONObject().put("code", 1).put("uri", uri.toString()).toString())
    }

    private fun takePersistablePermission(data: Intent, uri: Uri) {
        val flags = data.flags and (
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
    }

    private fun finishWithPayload(payload: String) {
        ResultReturner.returnData(intent) { out -> out.print(payload) }
        finish()
    }

    private fun finishWithError(message: String) {
        ResultReturner.returnData(intent) { out ->
            out.print(JSONObject().put("code", -1).put("error", message).toString())
        }
        finish()
    }

    private companion object {
        const val REQUEST_OPEN_TREE = 1006
    }
}
