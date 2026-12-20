package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.documentfile.provider.DocumentFile
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import com.ririv.infinity.androiddeviceapi.SafDocuments

object SafMkdirApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val root = resolveRoot(context, intent) ?: run {
            ResultReturner.returnPlainText(receiver, intent, "SafMkdir uri is required\n")
            return
        }
        val name = intent.getStringExtra(ApiContract.EXTRA_NAME)
        if (name.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "SafMkdir name is required\n")
            return
        }
        val created = root.createDirectory(name)
        if (created == null) {
            ResultReturner.returnPlainText(receiver, intent, "SafMkdir failed\n")
            return
        }
        ResultReturner.returnPlainText(receiver, intent, SafDocuments.toJson(created).toString() + "\n")
    }

    private fun resolveRoot(context: Context, intent: Intent): DocumentFile? {
        val uri = intent.getStringExtra(ApiContract.EXTRA_URI) ?: return null
        return SafDocuments.fromUri(context, uri)
    }
}
