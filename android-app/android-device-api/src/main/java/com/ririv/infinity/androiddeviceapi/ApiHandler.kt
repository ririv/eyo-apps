package com.ririv.infinity.androiddeviceapi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

fun interface ApiHandler {
    fun handle(receiver: BroadcastReceiver, context: Context, intent: Intent)
}
