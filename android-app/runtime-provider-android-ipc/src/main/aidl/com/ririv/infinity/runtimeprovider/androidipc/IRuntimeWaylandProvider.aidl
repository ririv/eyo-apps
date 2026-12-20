package com.ririv.infinity.runtimeprovider.androidipc;

import com.ririv.infinity.runtimeprovider.androidipc.IWaylandClientChannelSource;

/** Connects a Runtime Provider to its caller-owned Wayland compositor sessions. */
interface IRuntimeWaylandProvider {
    void attachClientChannelSource(IWaylandClientChannelSource source);
    void detachClientChannelSource(IWaylandClientChannelSource source);
}
