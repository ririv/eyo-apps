package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object VibrateApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val vibrator = context.resolveVibrator()
        if (vibrator == null || !vibrator.hasVibrator()) {
            ResultReturner.returnPlainText(receiver, intent, "Vibrator is unavailable\n")
            return
        }

        val pattern = intent.getLongArrayExtra(ApiContract.EXTRA_PATTERN)
        val durationMs = intent.getLongExtra(ApiContract.EXTRA_DURATION_MS, 300L).coerceAtLeast(1L)
        val amplitude = intent.getIntExtra(ApiContract.EXTRA_AMPLITUDE, VibrationEffect.DEFAULT_AMPLITUDE)

        val hasPattern = pattern != null && pattern.isNotEmpty()
        val effect = if (hasPattern) {
            VibrationEffect.createWaveform(pattern, -1)
        } else {
            VibrationEffect.createOneShot(durationMs, amplitude)
        }

        vibrator.vibrate(effect)

        val payload = JSONObject()
            .put("code", 1)
            .put("vibrated", true)
            .put("duration_ms", durationMs)
        if (hasPattern) {
            payload.put("pattern", JSONArray(pattern.toList()))
        }
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }

    private fun Context.resolveVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }
}
