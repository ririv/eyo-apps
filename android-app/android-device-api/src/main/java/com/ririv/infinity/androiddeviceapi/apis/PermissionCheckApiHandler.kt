package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object PermissionCheckApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val permissions = intent.getStringArrayExtra(ApiContract.EXTRA_PERMISSIONS).orEmpty()
        val items = JSONArray()
        var allGranted = true
        for (permission in permissions) {
            val granted = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
            allGranted = allGranted && granted
            items.put(JSONObject().put("permission", permission).put("granted", granted))
        }
        val payload = JSONObject().put("allGranted", allGranted).put("permissions", items).toString()
        ResultReturner.returnPlainText(receiver, intent, "$payload\n")
    }
}
