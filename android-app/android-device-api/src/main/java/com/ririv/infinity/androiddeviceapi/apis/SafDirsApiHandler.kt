package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object SafDirsApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val items = JSONArray()
        context.contentResolver.persistedUriPermissions.forEach { permission ->
            items.put(
                JSONObject()
                    .put("uri", permission.uri.toString())
                    .put("read", permission.isReadPermission)
                    .put("write", permission.isWritePermission)
                    .put("persisted_time", permission.persistedTime),
            )
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("dirs", items).toString() + "\n")
    }
}
