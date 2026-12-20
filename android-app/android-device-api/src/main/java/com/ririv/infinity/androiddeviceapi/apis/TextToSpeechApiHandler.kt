package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import com.ririv.infinity.androiddeviceapi.TtsActivity

object TextToSpeechApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val activityIntent = Intent(context, TtsActivity::class.java)
            .putExtras(intent.extras ?: android.os.Bundle())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ResultReturner.copyIntentExtras(intent, activityIntent)
        context.startActivity(activityIntent)
    }
}
