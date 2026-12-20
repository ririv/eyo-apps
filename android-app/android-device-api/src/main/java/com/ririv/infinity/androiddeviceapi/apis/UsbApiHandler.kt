package com.ririv.infinity.androiddeviceapi.apis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import com.ririv.infinity.androiddeviceapi.ApiHandler
import com.ririv.infinity.androiddeviceapi.ResultReturner
import org.json.JSONArray
import org.json.JSONObject

object UsbApiHandler : ApiHandler {
    override fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
        if (usbManager == null) {
            ResultReturner.returnPlainText(receiver, intent, "UsbManager is unavailable\n")
            return
        }

        val items = JSONArray()
        usbManager.deviceList.values.forEach { device ->
            items.put(
                JSONObject()
                    .put("device_name", device.deviceName)
                    .put("manufacturer_name", device.manufacturerName)
                    .put("product_name", device.productName)
                    .put("vendor_id", device.vendorId)
                    .put("product_id", device.productId),
            )
        }
        ResultReturner.returnPlainText(receiver, intent, JSONObject().put("devices", items).toString() + "\n")
    }
}
