package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object SensorApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (manager == null) {
            ResultReturner.returnPlainText(receiver, intent, "SensorManager is unavailable\n")
            return
        }

        val items = JSONArray()
        manager.getSensorList(Sensor.TYPE_ALL).forEach { sensor ->
            items.put(
                JSONObject()
                    .put("name", sensor.name)
                    .put("type", sensor.type)
                    .put("vendor", sensor.vendor)
                    .put("version", sensor.version)
                    .put("power", sensor.power)
                    .put("resolution", sensor.resolution)
                    .put("maximum_range", sensor.maximumRange),
            )
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("sensors", items).toString() + "\n")
    }
}
