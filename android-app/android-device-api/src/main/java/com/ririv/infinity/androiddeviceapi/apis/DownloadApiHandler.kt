package com.ririv.infinity.androiddeviceapi.apis

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object DownloadApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val url = intent.getStringExtra(ApiContract.EXTRA_URL)
        if (url.isNullOrBlank()) {
            ResultReturner.returnPlainText(receiver, intent, "Download url is required\n")
            return
        }

        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        if (downloadManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "DownloadManager is unavailable\n")
            return
        }

        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            intent.getStringExtra(ApiContract.EXTRA_TITLE_HINT)?.let(::setTitle)
            intent.getStringExtra(ApiContract.EXTRA_DESCRIPTION)?.let(::setDescription)
        }
        val id = downloadManager.enqueue(request)
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("download_id", id).put("url", url).toString() + "\n")
    }
}
