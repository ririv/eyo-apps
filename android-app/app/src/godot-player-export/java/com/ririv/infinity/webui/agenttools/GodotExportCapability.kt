package com.ririv.infinity.webui.agenttools

import android.content.Context
import com.ririv.infinity.godotapkexport.GodotApkExport

internal fun godotExportCapability(context: Context): GodotExportCapability? =
    GodotExportCapability { source, packageId, label, output ->
        GodotApkExport.write(context, source, packageId, label, output)
    }
