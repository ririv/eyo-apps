package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object SmsSendApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val number = intent.getStringExtra(ApiContract.EXTRA_NUMBER)
        val body = intent.getStringExtra(ApiContract.EXTRA_BODY)
        if (number.isNullOrBlank() || body.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "SmsSend number and body are required\n")
            return
        }

        SmsManager.getDefault().sendTextMessage(number, null, body, null, null)
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("sent", true).put("number", number).toString() + "\n")
    }
}
