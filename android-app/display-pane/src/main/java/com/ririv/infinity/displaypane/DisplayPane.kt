package com.ririv.infinity.displaypane

import android.graphics.Bitmap
import android.content.Context
import android.util.Size
import android.view.View
import kotlinx.coroutines.flow.StateFlow

interface DisplayPane {
    fun createView(context: Context): View

    fun captureSnapshot(callback: (Bitmap?) -> Unit) {
        callback(null)
    }

    fun capturePreview(limit: Size, callback: (DisplayPaneFrame?) -> Unit) {
        captureSnapshot { bitmap ->
            callback(bitmap?.let { DisplayPaneFrame.takePreview(it, limit) })
        }
    }

    fun dispose() = Unit

    fun clearAgentPointer() = Unit

    fun handleBack(): Boolean = false
}

/** Reports when the current preview size can expose its live output. */
interface RetainedDisplayPane : DisplayPane {
    val presentedViewSize: StateFlow<Size?>
}
