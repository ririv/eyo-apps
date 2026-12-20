package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.MicrophoneRecorderStore
import com.ririv.infinity.androiddeviceapi.ResultReturner

object MicrophoneRecordApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val payload = when (intent.getStringExtra(ApiContract.EXTRA_ACTION) ?: ApiContract.ACTION_INFO) {
            ApiContract.ACTION_START -> MicrophoneRecorderStore.start(context)
            ApiContract.ACTION_STOP -> MicrophoneRecorderStore.stop()
            else -> MicrophoneRecorderStore.info()
        }
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }
}
