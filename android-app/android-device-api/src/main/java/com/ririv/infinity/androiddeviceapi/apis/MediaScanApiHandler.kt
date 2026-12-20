package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object MediaScanApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val paths = buildList {
            intent.getStringExtra(ApiContract.EXTRA_PATH)?.let(::add)
            intent.getStringArrayExtra(ApiContract.EXTRA_FILES)?.forEach(::add)
        }.distinct().filter { it.isNotBlank() }

        if (paths.isEmpty()) {
            ResultReturner.returnPlainText(receiver, intent, "Media scan path is required\n")
            return
        }

        ResultReturner.returnData(receiver, intent) { out ->
            val items = JSONArray()
            val latch = CountDownLatch(paths.size)
            MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { path, uri ->
                items.put(JSONObject().put("path", path).put("uri", uri?.toString()))
                latch.countDown()
            }
            latch.await(10, TimeUnit.SECONDS)
            out.print(JSONObject().put("items", items).toString())
        }
    }
}
