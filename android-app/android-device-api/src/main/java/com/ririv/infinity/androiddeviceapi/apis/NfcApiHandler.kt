package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.nfc.NfcAdapter
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object NfcApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val adapter = NfcAdapter.getDefaultAdapter(context)
        val payload = JSONObject()
            .put("available", adapter != null)
            .put("enabled", adapter?.isEnabled == true)
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }
}
