package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import java.nio.charset.StandardCharsets

object SafReadApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val uri = intent.getStringExtra(ApiContract.EXTRA_URI)
        if (uri.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "SafRead uri is required\n")
            return
        }
        val text = context.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { input ->
            input.readBytes().toString(StandardCharsets.UTF_8)
        } ?: run {
            ResultReturner.returnPlainText(receiver, intent, "SafRead failed\n")
            return
        }
        ResultReturner.returnPlainText(receiver, intent, text)
    }
}
