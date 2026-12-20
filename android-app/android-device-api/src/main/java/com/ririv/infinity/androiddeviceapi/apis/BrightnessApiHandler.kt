package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object BrightnessApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        if (intent.hasExtra(ApiContract.EXTRA_VALUE)) {
            if (!Settings.System.canWrite(context)) {
                ResultReturner.returnPlainText(receiver, intent, "WRITE_SETTINGS permission is not granted\n")
                return
            }
            val value = intent.getIntExtra(ApiContract.EXTRA_VALUE, -1).coerceIn(0, 255)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
        }

        val brightness = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(-1)
        val mode = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
        }.getOrDefault(Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        val payload = JSONObject()
            .put("brightness", brightness)
            .put("mode", if (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) "automatic" else "manual")
            .put("can_write", Settings.System.canWrite(context))
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }
}
