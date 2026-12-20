package com.ririv.infinity.runtimeprovider.app

import android.app.Service
import android.content.Intent
import android.os.IBinder

class RuntimeProviderExecutionService : Service() {
    override fun onBind(intent: Intent): IBinder =
        (application as RuntimeProviderApplication).executionBinder
}

class RuntimeProviderControlService : Service() {
    override fun onBind(intent: Intent): IBinder =
        (application as RuntimeProviderApplication).controlBinder
}

class RuntimeProviderWaylandService : Service() {
    override fun onBind(intent: Intent): IBinder =
        (application as RuntimeProviderApplication).waylandBinder
}
