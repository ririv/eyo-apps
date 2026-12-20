package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object TelephonyDeviceInfoApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        if (tm == null) {
            ResultReturner.returnPlainText(receiver, intent, "TelephonyManager is unavailable\n")
            return
        }

        val payload = JSONObject()
            .put("network_operator_name", tm.networkOperatorName)
            .put("sim_operator_name", tm.simOperatorName)
            .put("network_country_iso", tm.networkCountryIso)
            .put("sim_country_iso", tm.simCountryIso)
            .put("phone_type", tm.phoneType)
            .put("data_network_type", tm.dataNetworkType)
            .put("voice_network_type", tm.voiceNetworkType)
            .put("is_data_enabled", runCatching { tm.isDataEnabled }.getOrNull())
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }
}
