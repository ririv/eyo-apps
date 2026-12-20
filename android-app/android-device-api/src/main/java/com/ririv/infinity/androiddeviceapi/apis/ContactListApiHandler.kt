package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object ContactListApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val limit = intent.getIntExtra(ApiContract.EXTRA_LIMIT, 100).coerceAtLeast(1)
        val query = intent.getStringExtra(ApiContract.EXTRA_QUERY)
        val items = JSONArray()
        val selection = if (query.isNullOrBlank()) null else "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val args = if (query.isNullOrBlank()) null else arrayOf("%$query%")
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE,
            ),
            selection,
            args,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext() && items.length() < limit) {
                items.put(
                    JSONObject()
                        .put("name", cursor.getString(0))
                        .put("number", cursor.getString(1))
                        .put("type", cursor.getInt(2)),
                )
            }
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("contacts", items).toString() + "\n")
    }
}
