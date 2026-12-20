package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object SmsInboxApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        ResultReturner.returnPlainText(receiver, intent, querySms(context, Uri.parse("content://sms/inbox"), intent).toString() + "\n")
    }
}

internal fun querySms(context: Context, uri: Uri, intent: Intent): JSONObject {
    val limit = intent.getIntExtra(ApiContract.EXTRA_LIMIT, 20).coerceAtLeast(1)
    val items = JSONArray()
    context.contentResolver.query(
        uri,
        arrayOf("address", "body", "date", "type", "thread_id", "read"),
        null,
        null,
        "date DESC",
    )?.use { cursor ->
        while (cursor.moveToNext() && items.length() < limit) {
            items.put(
                JSONObject()
                    .put("address", cursor.getString(0))
                    .put("body", cursor.getString(1))
                    .put("date", cursor.getLong(2))
                    .put("type", cursor.getInt(3))
                    .put("thread_id", cursor.getLong(4))
                    .put("read", cursor.getInt(5) == 1),
            )
        }
    }
    return JSONObject().put("messages", items)
}
