package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.ConsumerIrManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object InfraredFrequenciesApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val ir = context.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
        if (ir == null || !ir.hasIrEmitter()) {
            ResultReturner.returnPlainText(receiver, intent, "Consumer IR is unavailable\n")
            return
        }

        val items = JSONArray()
        ir.carrierFrequencies?.forEach { range ->
            items.put(JSONObject().put("min", range.minFrequency).put("max", range.maxFrequency))
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("frequencies", items).toString() + "\n")
    }
}
