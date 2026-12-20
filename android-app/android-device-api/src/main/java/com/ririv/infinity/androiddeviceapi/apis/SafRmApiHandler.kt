package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import com.ririv.infinity.androiddeviceapi.SafDocuments
import org.json.JSONObject

object SafRmApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val uri = intent.getStringExtra(ApiContract.EXTRA_URI)
        if (uri.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "SafRm uri is required\n")
            return
        }
        val document = SafDocuments.fromUri(context, uri)
        if (document == null) {
            ResultReturner.returnPlainText(receiver, intent, "SafRm target is unavailable\n")
            return
        }
        val deleted = document.delete()
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("deleted", deleted).put("uri", uri).toString() + "\n")
    }
}
