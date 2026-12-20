package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object CameraInfoApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (cameraManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "CameraManager is unavailable\n")
            return
        }

        val items = JSONArray()
        cameraManager.cameraIdList.forEach { cameraId ->
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            items.put(
                JSONObject()
                    .put("id", cameraId)
                    .put("facing", characteristics.readFacing())
                    .put("flash_available", characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true),
            )
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("cameras", items).toString() + "\n")
    }

    private fun CameraCharacteristics.readFacing(): String {
        return when (get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_FRONT -> "front"
            CameraCharacteristics.LENS_FACING_BACK -> "back"
            CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
            else -> "unknown"
        }
    }
}
