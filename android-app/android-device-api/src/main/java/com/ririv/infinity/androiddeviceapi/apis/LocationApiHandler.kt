package com.ririv.infinity.androiddeviceapi.apis

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object LocationApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val fineGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted && !coarseGranted) {
            ResultReturner.returnPlainText(receiver, intent, "Location permission is not granted\n")
            return
        }

        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (locationManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "LocationManager is unavailable\n")
            return
        }

        ResultReturner.returnPlainText(receiver, intent, readLastKnownLocation(locationManager) + "\n")
    }

    private fun readLastKnownLocation(locationManager: LocationManager): String {
        val enabledProviders = locationManager.getProviders(true)
        val candidate = enabledProviders
            .mapNotNull { provider ->
                runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
            }
            .maxWithOrNull(compareBy<Location> { it.time }.thenBy { -it.accuracy })

        val payload = JSONObject()
        payload.put("enabled_providers", JSONArray(enabledProviders))
        if (candidate == null) {
            payload.put("location", JSONObject.NULL)
            return payload.toString()
        }

        payload.put(
            "location",
            JSONObject().apply {
                put("provider", candidate.provider)
                put("latitude", candidate.latitude)
                put("longitude", candidate.longitude)
                if (candidate.hasAccuracy()) put("accuracy", candidate.accuracy)
                if (candidate.hasAltitude()) put("altitude", candidate.altitude)
                if (candidate.hasBearing()) put("bearing", candidate.bearing)
                if (candidate.hasSpeed()) put("speed", candidate.speed)
                put("time", candidate.time)
                put("elapsed_realtime_nanos", candidate.elapsedRealtimeNanos)
            },
        )
        return payload.toString()
    }
}
