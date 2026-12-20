package com.ririv.infinity.nativecli

import android.content.Context

interface NativeCliPlugin {
    fun prepare(context: Context): CliEnvPlan
}
