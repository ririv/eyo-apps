package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.MediaPlayerStore
import com.ririv.infinity.androiddeviceapi.ResultReturner

object MediaPlayerApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        when (intent.getStringExtra(ApiContract.EXTRA_ACTION) ?: ApiContract.ACTION_INFO) {
            ApiContract.ACTION_START -> {
                val source = intent.getStringExtra(ApiContract.EXTRA_URI) ?: intent.getStringExtra(ApiContract.EXTRA_URL)
                if (source.isNullOrBlank()) {
                    ResultReturner.returnPlainText(receiver, intent, "MediaPlayer uri or url is required\n")
                    return
                }
                MediaPlayerStore.start(context, source)
                ResultReturner.returnPlainText(receiver, intent, MediaPlayerStore.info().toString() + "\n")
            }

            ApiContract.ACTION_STOP -> {
                MediaPlayerStore.stop()
                ResultReturner.returnPlainText(receiver, intent, MediaPlayerStore.info().toString() + "\n")
            }

            else -> ResultReturner.returnPlainText(receiver, intent, MediaPlayerStore.info().toString() + "\n")
        }
    }
}
