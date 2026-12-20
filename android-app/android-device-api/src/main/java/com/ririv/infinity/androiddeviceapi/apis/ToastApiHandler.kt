package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Toast
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner

object ToastApiHandler : ApiHandler {
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val text = intent.getStringExtra(ApiContract.EXTRA_TEXT)
        if (text.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "Toast text is required\n")
            return
        }

        ResultReturner.returnData(receiver, intent) { _ ->
            mainHandler.post {
                Toast.makeText(
                    context,
                    text,
                    if (intent.getBooleanExtra(ApiContract.EXTRA_SHORT, false)) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
                ).apply {
                    setGravity(intent.readToastGravity(), 0, 0)
                    show()
                }
            }
        }
    }

    private fun Intent.readToastGravity(): Int = when (getStringExtra(ApiContract.EXTRA_GRAVITY)) {
        ApiContract.GRAVITY_TOP -> Gravity.TOP
        ApiContract.GRAVITY_BOTTOM -> Gravity.BOTTOM
        else -> Gravity.CENTER
    }
}
