package com.ririv.infinity

import android.app.Application
import android.content.res.Configuration
import com.ririv.infinity.webui.AppAgentSession
import com.ririv.infinity.floatingchat.FloatingChatService

class InfinityApplication : Application(), FloatingChatService.WidgetHost {
    // 按会话入口延迟创建；应用进程启动本身不创建 WebView，也不启动 app-server。
    private val agentSessionLazy = lazy { AppAgentSession(this) }
    internal val agentSession by agentSessionLazy

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (agentSessionLazy.isInitialized()) agentSession.refreshFloatingTheme()
    }

    override fun onFloatingWidgetTapped() = agentSession.floating.openFromWidget()

    override fun onFloatingServiceStopped() = agentSession.floating.onServiceStopped()
}
