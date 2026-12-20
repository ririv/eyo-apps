package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import com.ririv.infinity.androiddeviceapi.SafDocuments

object SafStatApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val uri = intent.getStringExtra(ApiContract.EXTRA_URI)
        if (uri.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "SafStat uri is required\n")
            return
        }
        val document = SafDocuments.fromUri(context, uri)
        if (document == null) {
            ResultReturner.returnPlainText(receiver, intent, "SafStat target is unavailable\n")
            return
        }
        ResultReturner.returnPlainText(receiver, intent, SafDocuments.toJson(document).toString() + "\n")
    }
}
