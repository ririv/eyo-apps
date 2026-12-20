package com.ririv.infinity.androiddeviceapi.apis

import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject
import java.io.File

object WallpaperApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val wallpaperManager = WallpaperManager.getInstance(context)
        val source = intent.getStringExtra(ApiContract.EXTRA_URI) ?: intent.getStringExtra(ApiContract.EXTRA_PATH)
        if (!source.isNullOrBlank()) {
            val inputStream = if (source.startsWith("content://")) {
                context.contentResolver.openInputStream(Uri.parse(source))
            } else {
                File(source).inputStream()
            }
            inputStream.use { stream ->
                if (stream == null) {
                    ResultReturner.returnPlainText(receiver, intent, "Wallpaper input is unavailable\n")
                    return
                }
                wallpaperManager.setStream(stream)
            }
        }

        val payload = JSONObject()
            .put("desired_min_width", wallpaperManager.desiredMinimumWidth)
            .put("desired_min_height", wallpaperManager.desiredMinimumHeight)
            .put("supported", wallpaperManager.isWallpaperSupported)
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }
}
