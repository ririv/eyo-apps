package com.ririv.infinity.webui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.Lifecycle
import com.ririv.infinity.InfinityApplication
import com.ririv.infinity.MainActivity
import com.ririv.infinity.floatingchat.FloatingChatService
import com.ririv.infinity.floatingchat.FloatingConversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppAgentSessionTest {
    @Test
    fun headlessAttachmentCanReadSessionsAndSurvivesMainActivity() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<InfinityApplication>()
        val session = app.agentSession
        assertFalse(session.hasWindow)

        checkResult(withTimeout(60_000) { session.host.callFromClient(attach) })
        checkResult(withTimeout(15_000) { session.host.callFromClient(listThreads) })
        val engine = session.host.readyEngine
        assertNotNull(engine)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertSame(session, (activity.application as InfinityApplication).agentSession)
            }
            assertTrue(session.hasWindow)
        }

        assertFalse(session.hasWindow)
        assertSame(engine, session.host.readyEngine)
        checkResult(withTimeout(15_000) { session.host.callFromClient(listThreads) })
    }

    @Test
    fun nativeActivityFeedReadsCurrentThreadWithoutMainActivity() = runBlocking {
        val session = ApplicationProvider.getApplicationContext<InfinityApplication>().agentSession
        assertFalse(session.hasWindow)
        // 先通过同一嵌入连接取一个已存在的会话，不创建消息、任务或新的磁盘会话。
        checkResult(withTimeout(60_000) { session.host.callFromClient(attach) })
        val response = JSONObject(withTimeout(15_000) { session.host.callFromClient(listThreads) })
        val threads = response.getJSONObject("result").getJSONArray("data")
        assumeTrue("需要至少一个已有会话", threads.length() > 0)
        val thread = threads.getJSONObject(0)
        val activity = withTimeout(15_000) { session.host.conversationActivity.follow(thread.getString("id")).first() }
        assertTrue("原生读取未获得已知状态", activity != NativeThreadActivity.UNAVAILABLE)
        assertFalse(session.hasWindow)
    }

    @Test
    fun widgetServiceKeepsNativeAssistantAfterMainActivityCloses() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<InfinityApplication>()
        assumeTrue("真机需授予悬浮窗权限", Settings.canDrawOverlays(app))
        val session = app.agentSession
        val prefs = app.getSharedPreferences("floating-assistant", Context.MODE_PRIVATE)
        val previous = prefs.getString("selection", null)
        val previousConversation = session.floating.readConversation().conversation
        session.floating.selectFromWeb(FloatingConversation.Unselected)
        prefs.edit().putString("selection", """{"type":"disabled"}""").commit()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    PendingIntent.getForegroundService(app, 0, Intent(app, FloatingChatService::class.java)
                        .setAction(FloatingChatService.ACTION_OPEN_WIDGET), PendingIntent.FLAG_IMMUTABLE).send()
                }
                withTimeout(30_000) {
                    while (withContext(Dispatchers.Main.immediate) { session.floating.windows.externalConversation() } == null) delay(50)
                }
            }
            assertFalse(session.hasWindow)
            assertSame(FloatingConversation.Unselected, withContext(Dispatchers.Main.immediate) {
                session.floating.windows.externalConversation()
            })
        } finally {
            session.floating.disable()
            session.floating.selectFromWeb(previousConversation)
            prefs.edit().putString("selection", previous).commit()
        }
    }

    @Test
    fun appSwitchKeepsMainWebViewInItsOriginalParentWhileAssistantIsEnabled() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<InfinityApplication>()
        assumeTrue("真机需授予悬浮窗权限", Settings.canDrawOverlays(app))
        val session = app.agentSession
        val prefs = app.getSharedPreferences("floating-assistant", Context.MODE_PRIVATE)
        val previous = prefs.getString("selection", null)
        val previousConversation = session.floating.readConversation().conversation
        prefs.edit().putString("selection", """{"type":"disabled"}""").commit()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var web: WebView
                lateinit var parent: ViewGroup
                scenario.onActivity { activity ->
                    web = checkNotNull(findWebView(activity.window.decorView))
                    parent = web.parent as ViewGroup
                }
                session.floating.selectFromWeb(FloatingConversation.Unselected)
                session.floating.enable()
                repeat(2) {
                    shell("am start -W -a android.settings.SETTINGS")
                    withTimeout(10_000) {
                        while (scenario.state != Lifecycle.State.CREATED) delay(80)
                    }
                    withContext(Dispatchers.Main.immediate) {
                        assertSame(parent, web.parent)
                        assertSame(FloatingConversation.Unselected, session.floating.windows.externalConversation())
                    }
                    shell("am start -W -n ${app.packageName}/${MainActivity::class.java.name}")
                    withTimeout(10_000) {
                        while (scenario.state != Lifecycle.State.RESUMED) delay(80)
                    }
                    scenario.onActivity { activity ->
                        assertSame(web, findWebView(activity.window.decorView))
                        assertSame(parent, web.parent)
                    }
                }
            }
        } finally {
            session.floating.disable()
            session.floating.selectFromWeb(previousConversation)
            prefs.edit().putString("selection", previous).commit()
        }
    }

    @Test
    fun floatingSelectionTracksWebAndSurvivesReturningToTheActivity() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<InfinityApplication>()
        assumeTrue("真机需授予悬浮窗权限", Settings.canDrawOverlays(app))
        val session = app.agentSession
        checkResult(withTimeout(60_000) { session.host.callFromClient(attach) })
        val listTwoThreads = """{"jsonrpc":"2.0","id":"shared-selection-list","method":"thread/list","params":{"limit":2}}"""
        val threads = JSONObject(withTimeout(15_000) { session.host.callFromClient(listTwoThreads) })
            .getJSONObject("result").getJSONArray("data")
        assumeTrue("需要两个已有会话", threads.length() >= 2)
        val first = FloatingConversation.Thread(threads.getJSONObject(0).getString("id"))
        val second = FloatingConversation.Thread(threads.getJSONObject(1).getString("id"))
        val previous = session.floating.readConversation().conversation
        val prefs = app.getSharedPreferences("floating-assistant", Context.MODE_PRIVATE)
        val previousPreference = prefs.getString("selection", null)
        suspend fun awaitBinding(thread: FloatingConversation) = withTimeout(15_000) {
            while (withContext(Dispatchers.Main.immediate) { session.floating.windows.externalConversation() } != thread)
                delay(50)
        }

        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                session.floating.selectFromWeb(second)
                session.floating.enable()
                awaitBinding(second)

                // 主界面选 A 后直接从系统离开，后台窗口不能继续展示 B。
                session.floating.selectFromWeb(first)
                shell("am start -W -a android.settings.SETTINGS")
                awaitBinding(first)

                session.floating.selectConversation(second.id)
                awaitBinding(second)
                shell("am start -W -n ${app.packageName}/${MainActivity::class.java.name}")
                val reply = FloatingAssistantRpc(session.floating).handle(
                    "i-platform/floatingAssistant", JSONObject().put("action", "readConversation"), 1,
                )
                val selection = JSONObject(checkNotNull(reply)).getJSONObject("result").getJSONObject("conversation")
                assertEquals(second, FloatingConversation.parse(selection))
            }
        } finally {
            session.floating.disable()
            session.floating.selectFromWeb(previous)
            prefs.edit().putString("selection", previousPreference).commit()
        }
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findWebView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun shell(command: String) {
        val result = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(result).use { it.readBytes() }
    }

    private fun checkResult(reply: String) {
        val response = JSONObject(reply)
        assertTrue("JSON-RPC 错误码：${response.optJSONObject("error")?.optInt("code")}", response.has("result"))
    }

    private companion object {
        const val listThreads = """{"jsonrpc":"2.0","id":"native-list","method":"thread/list","params":{"limit":1}}"""
        val attach = """
            {"jsonrpc":"2.0","id":"native-attach","method":"ext/client/attach","params":{
              "clientInfo":{"name":"app-ui","version":"0.0.1","title":"Eyo"},
              "capabilities":{"experimentalApi":true,"requestAttestation":false}
            }}
        """.trimIndent()
    }
}
