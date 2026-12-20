package com.ririv.infinity.webui.agenttools

import android.content.Context
import android.graphics.Bitmap
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId

@Suppress("UNUSED_PARAMETER")
internal fun createGodotPreviewTool(
    context: Context,
    prepareDisplay: suspend (AgentViewportThreadId) -> Int,
    onTaskIcon: (AgentViewportThreadId, AndroidDisplayTaskId, Bitmap?) -> Unit,
    callJsonRpc: suspend (String) -> String,
): AndroidPlatformTools.Provider? = null
