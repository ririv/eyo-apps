package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object TorchApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (cameraManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "CameraManager is unavailable\n")
            return
        }

        val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
            val characteristics = cameraManager.getCameraCharacteristics(id)
            characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        if (cameraId == null) {
            ResultReturner.returnPlainText(receiver, intent, "No torch capable camera was found\n")
            return
        }

        val enabled = intent.getBooleanExtra(ApiContract.EXTRA_ENABLE, true)
        cameraManager.setTorchMode(cameraId, enabled)
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("enabled", enabled).put("camera_id", cameraId).toString() + "\n")
    }
}
