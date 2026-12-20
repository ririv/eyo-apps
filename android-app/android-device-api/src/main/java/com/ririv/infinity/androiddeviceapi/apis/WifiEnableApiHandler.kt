package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.net.wifi.WifiManager
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object WifiEnableApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "WifiManager is unavailable\n")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ResultReturner.returnPlainText(receiver, intent, "WifiEnable is not supported on Android 10+\n")
            return
        }
        @Suppress("DEPRECATION")
        val result = wifiManager.setWifiEnabled(intent.getBooleanExtra(ApiContract.EXTRA_ENABLE, true))
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("changed", result).put("enabled", wifiManager.isWifiEnabled).toString() + "\n")
    }
}
