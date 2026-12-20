package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject
import kotlin.math.round

object BatteryStatusApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        ResultReturner.returnPlainText(receiver, intent, readBatteryStatus(context) + "\n")
    }

    private fun readBatteryStatus(context: Context): String {
        val statusIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: Intent()
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

        val payload = JSONObject()
        payload.put("present", statusIntent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false))
        payload.putOpt("technology", statusIntent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY))
        payload.put("health", decodeHealth(statusIntent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)))
        payload.put("plugged", decodePlugged(statusIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)))
        payload.put("status", decodeStatus(statusIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)))
        readTemperature(statusIntent)?.let { payload.put("temperature", it) }
        payload.put("voltage", readVoltage(statusIntent))
        payload.put("level", statusIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1))
        payload.put("scale", statusIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1))

        batteryManager?.let { manager ->
            putIfKnown(payload, "current", manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
            putIfKnown(payload, "current_average", manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE))
            putIfKnown(payload, "percentage", manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            putIfKnown(payload, "charge_counter", manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))
            val energy = manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
            if (energy != Long.MIN_VALUE) {
                payload.put("energy", energy)
            }
        }

        return payload.toString()
    }

    private fun putIfKnown(json: JSONObject, key: String, value: Int) {
        if (value != Int.MIN_VALUE) {
            json.put(key, value)
        }
    }

    private fun readTemperature(intent: Intent): Double? {
        val raw = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        if (raw == Int.MIN_VALUE) return null
        return round((raw / 10.0) * 10.0) / 10.0
    }

    private fun readVoltage(intent: Intent): Int {
        val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
        if (voltage in 1..99) return voltage * 1000
        return voltage
    }

    private fun decodeHealth(value: Int): String = when (value) {
        BatteryManager.BATTERY_HEALTH_COLD -> "COLD"
        BatteryManager.BATTERY_HEALTH_DEAD -> "DEAD"
        BatteryManager.BATTERY_HEALTH_GOOD -> "GOOD"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "OVERHEAT"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "OVER_VOLTAGE"
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "UNSPECIFIED_FAILURE"
        BatteryManager.BATTERY_HEALTH_UNKNOWN -> "UNKNOWN"
        else -> value.toString()
    }

    private fun decodePlugged(value: Int): String = when (value) {
        0 -> "UNPLUGGED"
        BatteryManager.BATTERY_PLUGGED_AC -> "PLUGGED_AC"
        BatteryManager.BATTERY_PLUGGED_USB -> "PLUGGED_USB"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "PLUGGED_WIRELESS"
        BatteryManager.BATTERY_PLUGGED_DOCK -> "PLUGGED_DOCK"
        else -> "PLUGGED_$value"
    }

    private fun decodeStatus(value: Int): String = when (value) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "CHARGING"
        BatteryManager.BATTERY_STATUS_DISCHARGING -> "DISCHARGING"
        BatteryManager.BATTERY_STATUS_FULL -> "FULL"
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "NOT_CHARGING"
        BatteryManager.BATTERY_STATUS_UNKNOWN -> "UNKNOWN"
        else -> value.toString()
    }
}
