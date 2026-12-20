package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.CallLog
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object CallLogApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val limit = intent.getIntExtra(ApiContract.EXTRA_LIMIT, 20).coerceAtLeast(1)
        val items = JSONArray()
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
            ),
            null,
            null,
            "${CallLog.Calls.DATE} DESC",
        )?.use { cursor ->
            while (cursor.moveToNext() && items.length() < limit) {
                items.put(
                    JSONObject()
                        .put("number", cursor.getString(0))
                        .put("name", cursor.getString(1))
                        .put("type", cursor.getInt(2))
                        .put("date", cursor.getLong(3))
                        .put("duration", cursor.getLong(4)),
                )
            }
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("calls", items).toString() + "\n")
    }
}
