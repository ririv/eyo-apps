package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object ShareApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val text = intent.getStringExtra(ApiContract.EXTRA_TEXT)
        val uris = buildList {
            intent.getStringExtra(ApiContract.EXTRA_URI)?.let { add(it.toUri()) }
            intent.getStringArrayExtra(ApiContract.EXTRA_FILES)?.forEach { add(Uri.parse(it)) }
        }
        if (text.isNullOrBlank() && uris.isEmpty()) {
            ResultReturner.returnPlainText(receiver, intent, "Share text or uri is required\n")
            return
        }

        val shareIntent = if (uris.size > 1) {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = intent.getStringExtra(ApiContract.EXTRA_TYPE) ?: "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = intent.getStringExtra(ApiContract.EXTRA_TYPE) ?: if (uris.isEmpty()) "text/plain" else "*/*"
                uris.firstOrNull()?.let { putExtra(Intent.EXTRA_STREAM, it) }
            }
        }.apply {
            text?.let { putExtra(Intent.EXTRA_TEXT, it) }
            intent.getStringExtra(ApiContract.EXTRA_SUBJECT)?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val chooser = Intent.createChooser(shareIntent, intent.getStringExtra(ApiContract.EXTRA_CHOOSER_TITLE))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("shared", true).toString() + "\n")
    }
}
