package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object AudioInfoApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audioManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "AudioManager is unavailable\n")
            return
        }

        val payload = JSONObject()
            .put("mode", audioManager.mode)
            .put("music_active", audioManager.isMusicActive)
            .put("speakerphone_on", audioManager.isSpeakerphoneOn)
            .put("microphone_mute", audioManager.isMicrophoneMute)
            .put("bluetooth_sco_on", audioManager.isBluetoothScoOn)
            .put("wired_headset_on", audioManager.isWiredHeadsetOn)
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }
}
