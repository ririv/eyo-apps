package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import com.ririv.infinity.androiddeviceapi.SafDocuments
import org.json.JSONArray
import org.json.JSONObject

object SafLsApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val uri = intent.getStringExtra(ApiContract.EXTRA_URI)
        if (uri.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "SafLs uri is required\n")
            return
        }
        val root = SafDocuments.fromUri(context, uri)
        if (root == null || !root.exists() || !root.isDirectory) {
            ResultReturner.returnPlainText(receiver, intent, "SafLs directory is unavailable\n")
            return
        }
        val items = JSONArray()
        root.listFiles().forEach { items.put(SafDocuments.toJson(it)) }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("items", items).toString() + "\n")
    }
}
