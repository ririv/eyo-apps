package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object TelephonyCellInfoApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        if (telephonyManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "TelephonyManager is unavailable\n")
            return
        }

        val items = JSONArray()
        telephonyManager.allCellInfo.orEmpty().forEach { info ->
            items.put(JSONObject().put("registered", info.isRegistered).put("type", info.javaClass.simpleName))
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("cells", items).toString() + "\n")
    }
}
