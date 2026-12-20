package com.ririv.infinity.runtimeprovider.androidipc

/** Android Service action for an exec-server JSON-RPC transport. */
const val RUNTIME_PROVIDER_ANDROID_SERVICE_ACTION =
    "com.ririv.infinity.runtimeprovider.action.BIND_EXECUTION_PROVIDER"

/** Android Service action for the persistent Runtime Provider control protocol. */
const val RUNTIME_PROVIDER_CONTROL_SERVICE_ACTION =
    "com.ririv.infinity.runtimeprovider.action.BIND_CONTROL_PROVIDER"

/** Android Service action for the optional caller-owned Wayland channel source. */
const val RUNTIME_PROVIDER_WAYLAND_SERVICE_ACTION =
    "com.ririv.infinity.runtimeprovider.action.BIND_WAYLAND_PROVIDER"
