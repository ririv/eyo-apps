package com.ririv.infinity.browser

import android.graphics.Rect
import android.os.Messenger
import com.ririv.infinity.agentviewport.AgentBrowserToolbarAppearance
import com.ririv.infinity.agentviewport.AgentBrowserWindowProjection
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.displaypane.RetainedBrowserPage

/** The browser process has one native window, independently of its open pages. */
internal object BrowserHostWindow {
    data class Presentation(
        val session: BrowserSessionId,
        val page: RetainedBrowserPage,
        val boundsInDisplay: Rect,
        val interaction: Interaction,
        val toolbar: AgentBrowserToolbarAppearance?,
        val chrome: AgentBrowserWindowProjection?,
        val request: String,
        val owner: Messenger,
    )

    enum class Interaction { INTERACTIVE, PREVIEW_ONLY }

}
