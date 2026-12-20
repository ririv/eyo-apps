package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.ConsumerIrManager
import com.ririv.infinity.androiddeviceapi.ApiContract
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONObject

object InfraredTransmitApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val ir = context.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
        if (ir == null || !ir.hasIrEmitter()) {
            ResultReturner.returnPlainText(receiver, intent, "Consumer IR is unavailable\n")
            return
        }

        val frequency = intent.getIntExtra(ApiContract.EXTRA_FREQUENCY, 0)
        val pattern = intent.getIntArrayExtra(ApiContract.EXTRA_PATTERN)
        if (frequency <= 0 || pattern == null || pattern.isEmpty()) {
            ResultReturner.returnPlainText(receiver, intent, "Infrared frequency and pattern are required\n")
            return
        }

        ir.transmit(frequency, pattern)
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("frequency", frequency).put("transmitted", true).toString() + "\n")
    }
}
