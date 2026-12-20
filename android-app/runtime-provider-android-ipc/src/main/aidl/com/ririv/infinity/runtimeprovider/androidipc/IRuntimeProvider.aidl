package com.ririv.infinity.runtimeprovider.androidipc;

import android.os.ParcelFileDescriptor;

interface IRuntimeProvider {
    ParcelFileDescriptor openChannel();
}
