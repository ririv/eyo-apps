package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.TextUtils
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner

object ClipboardApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val version2 = intent.getStringExtra(ApiContract.EXTRA_API_VERSION) == "2"

        if (version2 && intent.getBooleanExtra(ApiContract.EXTRA_SET, false)) {
            ResultReturner.returnData(receiver, intent, object : ResultReturner.WithStringInput() {
                override fun trimInput(): Boolean = false

                override fun write(output: java.io.PrintWriter) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("", inputText))
                }
            })
            return
        }

        val explicitText = intent.getStringExtra(ApiContract.EXTRA_TEXT)
        if (!version2 && explicitText != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("", explicitText))
        }

        ResultReturner.returnData(receiver, intent) { out ->
            if (!version2 && explicitText == null) {
                val clipData = clipboard.primaryClip
                if (clipData != null) {
                    for (index in 0 until clipData.itemCount) {
                        val text = clipData.getItemAt(index).coerceToText(context)
                        if (!TextUtils.isEmpty(text)) {
                            out.print(text)
                        }
                    }
                }
            }
        }
    }
}
