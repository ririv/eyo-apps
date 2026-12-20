package com.ririv.infinity.runtimeprovider.client

import android.content.ComponentName

data class RuntimeProviderCandidate(
    val component: ComponentName,
    val displayName: String,
    val control: RuntimeProviderControlCapability,
    val wayland: RuntimeProviderWaylandCapability,
) {
    val id: String
        get() = component.flattenToString()
}

sealed interface RuntimeProviderControlCapability {
    data object Unsupported : RuntimeProviderControlCapability

    data class Available(
        val component: ComponentName,
    ) : RuntimeProviderControlCapability
}

sealed interface RuntimeProviderWaylandCapability {
    data object Unsupported : RuntimeProviderWaylandCapability

    data class Available(
        val component: ComponentName,
    ) : RuntimeProviderWaylandCapability
}
