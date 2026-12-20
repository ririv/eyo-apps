package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.biometric.BiometricManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object FingerprintApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val biometricManager = BiometricManager.from(context)
        val canAuthenticate = biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        val payload = JSONObject()
            .put("available", canAuthenticate == BiometricManager.BIOMETRIC_SUCCESS)
            .put("code", canAuthenticate)
        ResultReturner.returnPlainText(receiver, intent, payload.toString() + "\n")
    }
}
