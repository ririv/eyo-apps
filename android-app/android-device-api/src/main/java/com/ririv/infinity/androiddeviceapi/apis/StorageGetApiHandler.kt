package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.MediaActivity
import com.ririv.infinity.androiddeviceapi.ResultReturner

object StorageGetApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val activityIntent = Intent(context, MediaActivity::class.java)
            .putExtras(intent.extras ?: android.os.Bundle())
            .putExtra(ApiContract.EXTRA_MEDIA_ACTION, ApiContract.MEDIA_ACTION_PICK_FILE)
            .putExtra(ApiContract.EXTRA_ALLOW_MULTIPLE, false)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ResultReturner.copyIntentExtras(intent, activityIntent)
        context.startActivity(activityIntent)
    }
}
