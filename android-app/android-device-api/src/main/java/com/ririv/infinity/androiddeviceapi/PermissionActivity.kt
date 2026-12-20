package com.ririv.infinity.androiddeviceapi

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class PermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val permissions = intent.getStringArrayExtra(ApiContract.EXTRA_PERMISSIONS).orEmpty()
        if (permissions.isEmpty()) {
            finishWithPayload(buildPayload(emptyArray()))
            return
        }
        ActivityCompat.requestPermissions(this, permissions, REQUEST_CODE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CODE) return
        finishWithPayload(buildPayload(permissions))
    }

    private fun finishWithPayload(payload: String) {
        ResultReturner.returnData(intent) { out -> out.print(payload) }
        finish()
    }

    private fun buildPayload(permissions: Array<out String>): String {
        val items = JSONArray()
        var allGranted = true
        for (permission in permissions) {
            val granted = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
            allGranted = allGranted && granted
            items.put(
                JSONObject()
                    .put("permission", permission)
                    .put("granted", granted),
            )
        }
        return JSONObject()
            .put("allGranted", allGranted)
            .put("permissions", items)
            .toString()
    }

    private companion object {
        const val REQUEST_CODE = 1001
    }
}
