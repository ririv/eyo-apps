package com.ririv.infinity.androiddeviceapi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class ApiReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val method = intent.getStringExtra(ApiContract.EXTRA_API_METHOD)
        if (method.isNullOrBlank()) {
            ResultReturner.noteDone(this, intent)
            return
        }

        val handler = ApiRegistry.get(method)
        if (handler == null) {
            ResultReturner.returnPlainText(
                caller = this,
                intent = intent,
                text = "Unsupported api_method: $method\n",
            )
            return
        }

        try {
            handler.handle(this, context, intent)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to handle method=$method", t)
            ResultReturner.returnPlainText(
                caller = this,
                intent = intent,
                text = "Api error: ${t.message ?: t::class.java.simpleName}\n",
            )
        }
    }

    private companion object {
        const val TAG = "DeviceApi"
    }
}
