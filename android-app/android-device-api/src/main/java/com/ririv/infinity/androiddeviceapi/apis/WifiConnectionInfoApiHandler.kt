package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object WifiConnectionInfoApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "WifiManager is unavailable\n")
            return
        }

        val info = wifiManager.connectionInfo
        val payload = JSONObject()
            .put("enabled", wifiManager.isWifiEnabled)
            .put("ssid", info?.ssid)
            .put("bssid", info?.bssid)
            .put("ip_address", info?.ipAddress)
            .put("link_speed", info?.linkSpeed)
            .put("rssi", info?.rssi)
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }
}
