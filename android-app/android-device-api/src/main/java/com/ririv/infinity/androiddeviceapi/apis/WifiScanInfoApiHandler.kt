package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object WifiScanInfoApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "WifiManager is unavailable\n")
            return
        }

        val items = JSONArray()
        wifiManager.scanResults.orEmpty().forEach { result ->
            items.put(
                JSONObject()
                    .put("ssid", result.SSID)
                    .put("bssid", result.BSSID)
                    .put("capabilities", result.capabilities)
                    .put("frequency", result.frequency)
                    .put("level", result.level),
            )
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("networks", items).toString() + "\n")
    }
}
