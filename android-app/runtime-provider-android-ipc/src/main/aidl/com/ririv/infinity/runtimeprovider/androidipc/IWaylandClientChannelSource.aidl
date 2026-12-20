package com.ririv.infinity.runtimeprovider.androidipc;

import android.os.ParcelFileDescriptor;

/** Supplies a fresh Wayland client connection for one Agent thread. */
interface IWaylandClientChannelSource {
    ParcelFileDescriptor openClientChannel(String threadId);
}
