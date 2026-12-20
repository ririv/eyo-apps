package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object VolumeApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audioManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "AudioManager is unavailable\n")
            return
        }

        val streamType = intent.readStreamType()
        val maxVolume = audioManager.getStreamMaxVolume(streamType)
        val minVolume = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) audioManager.getStreamMinVolume(streamType) else 0
        if (intent.hasExtra(ApiContract.EXTRA_VOLUME)) {
            val flags = if (intent.getBooleanExtra(ApiContract.EXTRA_SHOW_UI, false)) AudioManager.FLAG_SHOW_UI else 0
            val target = intent.getIntExtra(ApiContract.EXTRA_VOLUME, audioManager.getStreamVolume(streamType))
                .coerceIn(minVolume, maxVolume)
            audioManager.setStreamVolume(streamType, target, flags)
        }

        val currentVolume = audioManager.getStreamVolume(streamType)
        val payload = JSONObject()
            .put("code", 1)
            .put("stream", intent.readStreamName())
            .put("volume", currentVolume)
            .put("min_volume", minVolume)
            .put("max_volume", maxVolume)
            .put("muted", audioManager.isStreamMute(streamType))
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }

    private fun Intent.readStreamType(): Int = when (getStringExtra(ApiContract.EXTRA_STREAM)) {
        ApiContract.STREAM_ALARM -> AudioManager.STREAM_ALARM
        ApiContract.STREAM_NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
        ApiContract.STREAM_RING -> AudioManager.STREAM_RING
        ApiContract.STREAM_SYSTEM -> AudioManager.STREAM_SYSTEM
        ApiContract.STREAM_VOICE_CALL -> AudioManager.STREAM_VOICE_CALL
        else -> AudioManager.STREAM_MUSIC
    }

    private fun Intent.readStreamName(): String = when (readStreamType()) {
        AudioManager.STREAM_ALARM -> ApiContract.STREAM_ALARM
        AudioManager.STREAM_NOTIFICATION -> ApiContract.STREAM_NOTIFICATION
        AudioManager.STREAM_RING -> ApiContract.STREAM_RING
        AudioManager.STREAM_SYSTEM -> ApiContract.STREAM_SYSTEM
        AudioManager.STREAM_VOICE_CALL -> ApiContract.STREAM_VOICE_CALL
        else -> ApiContract.STREAM_MUSIC
    }
}
