package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.DialogActivity
import com.ririv.infinity.androiddeviceapi.ResultReturner

object DialogApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val activityIntent = Intent(context, DialogActivity::class.java)
            .putExtras(intent.extras ?: android.os.Bundle())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ResultReturner.copyIntentExtras(intent, activityIntent)
        context.startActivity(activityIntent)
    }
}
