package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.PermissionActivity
import com.ririv.infinity.androiddeviceapi.ResultReturner

object PermissionRequestApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val permissions = intent.getStringArrayExtra(ApiContract.EXTRA_PERMISSIONS).orEmpty()
        if (permissions.isEmpty()) {
            ResultReturner.returnPlainText(receiver, intent, """{"allGranted":true,"permissions":[]}""" + "\n")
            return
        }
        val activityIntent = Intent(context, PermissionActivity::class.java)
            .putExtras(intent.extras ?: android.os.Bundle())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ResultReturner.copyIntentExtras(intent, activityIntent)
        context.startActivity(activityIntent)
    }
}
