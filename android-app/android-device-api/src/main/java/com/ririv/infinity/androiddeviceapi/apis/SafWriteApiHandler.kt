package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject
import java.nio.charset.StandardCharsets

object SafWriteApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val uri = intent.getStringExtra(ApiContract.EXTRA_URI)
        if (uri.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "SafWrite uri is required\n")
            return
        }

        val text = intent.getStringExtra(ApiContract.EXTRA_TEXT)
        if (text == null) {
            ResultReturner.returnPlainText(receiver, intent, "SafWrite text is required\n")
            return
        }

        context.contentResolver.openOutputStream(android.net.Uri.parse(uri), "wt")?.use { output ->
            output.write(text.toByteArray(StandardCharsets.UTF_8))
        } ?: run {
            ResultReturner.returnPlainText(receiver, intent, "SafWrite failed\n")
            return
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("written", true).put("uri", uri).toString() + "\n")
    }
}
