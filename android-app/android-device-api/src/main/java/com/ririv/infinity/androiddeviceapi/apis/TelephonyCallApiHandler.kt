package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object TelephonyCallApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val number = intent.getStringExtra(ApiContract.EXTRA_NUMBER)
        if (number.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "TelephonyCall number is required\n")
            return
        }
        val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(callIntent)
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("calling", true).put("number", number).toString() + "\n")
    }
}
