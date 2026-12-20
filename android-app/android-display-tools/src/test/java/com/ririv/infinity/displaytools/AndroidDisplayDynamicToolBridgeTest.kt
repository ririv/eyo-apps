package com.ririv.infinity.displaytools

import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportPane
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.virtualdisplay.AndroidDisplayControl
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo
import com.ririv.infinity.virtualdisplay.AndroidDisplayGeometry
import com.ririv.infinity.virtualdisplay.AndroidDisplayInput
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidDisplayDynamicToolBridgeTest {
    private val threadId = AgentViewportThreadId("thread")
    private val noSnapshot: ((android.graphics.Bitmap?) -> Unit) -> Unit = { callback -> callback(null) }

    private fun AgentViewportViewModel.bindTestDisplay(
        thread: AgentViewportThreadId,
        control: AndroidDisplayControl,
        capture: ((android.graphics.Bitmap?) -> Unit) -> Unit,
    ): AutoCloseable {
        openAndroidDisplay(thread)
        val pane = state.value.workspaces.getValue(thread).pane as AgentViewportPane.Android
        return bindAndroidDisplay(thread, pane, control, capture)
    }

    private fun params(tool: String, args: JSONObject = JSONObject()) = JSONObject()
        .put("namespace", "android_display").put("tool", tool).put("arguments", args)
        .put("threadId", threadId.value)

    private fun bridge(
        viewport: AgentViewportViewModel,
        requireBackend: () -> Unit = {},
        readUiTree: suspend (AndroidDisplayInfo) -> JSONObject = { error("本测试没有发起控件树读取") },
        capture: suspend (AgentViewportThreadId) -> String?,
    ) = AndroidDisplayDynamicToolBridge(viewport, requireBackend, capture, readUiTree)

    private fun fakeDisplay(id: Int) = object : AndroidDisplayControl {
        override suspend fun geometry() = AndroidDisplayGeometry("display-$id", AndroidDisplayInfo(id, 1080, 1920))
        override suspend fun launch(component: String) = Unit
        override suspend fun input(input: AndroidDisplayInput, geometryId: String) = error("本测试不注入输入")
    }

    @Test fun treeReadsOnlyTheRequestingThreadsDisplayWithoutCreatingTouchObservation(): Unit = runBlocking {
        val viewport = AgentViewportViewModel()
        var readDisplay: Int? = null
        val tools = bridge(viewport, readUiTree = {
            readDisplay = it.displayId
            JSONObject().put("packageName", "com.example").put("nodes", JSONArray()).put("truncated", false)
        }) { error("读取树不需要截图") }
        viewport.bindTestDisplay(threadId, fakeDisplay(7), noSnapshot).use {
            viewport.bindTestDisplay(AgentViewportThreadId("other"), fakeDisplay(8), noSnapshot).use {
                val capture = tools.execute(params("ui_tree")).getJSONArray("contentItems")
                val result = JSONObject(capture.getJSONObject(0).getString("text"))
                assertEquals(7, readDisplay)
                assertEquals("com.example", result.getString("packageName"))
                assertEquals("displayPixels", result.getString("coordinateSpace"))
                assertEquals(1080, result.getInt("width"))
                val touch = JSONObject().put("action", "tap").put("x", 0.5).put("y", 0.5)
                assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("touch", touch)) } }
            }
        }
    }

    @Test fun replacingTheDisplayDuringTreeReadRejectsTheOldResult(): Unit = runBlocking {
        val viewport = AgentViewportViewModel()
        viewport.bindTestDisplay(threadId, fakeDisplay(7), noSnapshot).use {
            var replacement: AutoCloseable? = null
            val tools = bridge(viewport, readUiTree = {
                viewport.removeThread(threadId)
                replacement = viewport.bindTestDisplay(threadId, fakeDisplay(9), noSnapshot)
                JSONObject()
            }) { error("读取树不需要截图") }
            try {
                assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("ui_tree")) } }
            } finally {
                replacement?.close()
            }
        }
    }

    @Test fun switchingThreadsWaitsForTheNewDisplayBinding(): Unit = runBlocking {
        val viewport = AgentViewportViewModel()
        val control = object : AndroidDisplayControl {
            override suspend fun geometry() = AndroidDisplayGeometry("geometry", AndroidDisplayInfo(7, 1080, 1920))
            override suspend fun launch(component: String) = Unit
            override suspend fun input(input: AndroidDisplayInput, geometryId: String) = Unit
        }
        val oldBinding = viewport.bindTestDisplay(AgentViewportThreadId("previous"), control, noSnapshot)
        viewport.openAndroidDisplay(threadId)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { viewport.requireAndroidDisplay(threadId) }
        assertFalse(waiting.isCompleted)
        viewport.bindTestDisplay(threadId, control, noSnapshot).use {
            oldBinding.close()
            assertSame(control, waiting.await())
            assertSame(control, viewport.requireAndroidDisplay(threadId))
        }
    }

    @Test fun disconnectedAdbDoesNotOpenAnUnusableWorkspace() {
        val viewport = AgentViewportViewModel()
        val tools = bridge(viewport, { error("ADB 未连接") }) { null }
        assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("open")) } }
        assertTrue(viewport.state.value.workspaces.isEmpty())
    }

    @Test fun toolsUseTheBoundVirtualDisplayAndReturnAnImageForScreenshots() = runBlocking {
        val viewport = AgentViewportViewModel()
        val launches = mutableListOf<String>()
        val inputs = mutableListOf<AndroidDisplayInput>()
        val binding = viewport.bindTestDisplay(threadId, object : AndroidDisplayControl {
            override suspend fun geometry() = AndroidDisplayGeometry("geometry-1", AndroidDisplayInfo(7, 1080, 1920))
            override suspend fun launch(component: String) { launches += component }
            override suspend fun input(input: AndroidDisplayInput, geometryId: String) {
                geometry().requireCurrent(geometryId)
                inputs += input
            }
        }, noSnapshot)
        val tools = bridge(viewport) { "data:image/png;base64,AAA" }
        try {
            val opened = tools.execute(params("open"))
            assertTrue(opened.getBoolean("success"))
            assertTrue(opened.getJSONArray("contentItems").getJSONObject(0).getString("text").contains("\"width\":1080"))
            tools.execute(params("launch", JSONObject().put("component", "com.example/.Main")))
            tools.execute(params("key", JSONObject().put("keyCode", 4)))
            val screenshot = tools.execute(params("screenshot")).getJSONArray("contentItems")
            val metadata = JSONObject(screenshot.getJSONObject(0).getString("text"))
            assertEquals("geometry-1", metadata.getString("geometryId"))
            assertEquals("normalizedContent", metadata.getString("coordinateSpace"))
            assertEquals(1080, metadata.getInt("width"))
            assertEquals(1920, metadata.getInt("height"))
            val image = screenshot.getJSONObject(1)
            assertEquals("inputImage", image.getString("type"))
            assertEquals("data:image/png;base64,AAA", image.getString("imageUrl"))
            tools.execute(params("touch", JSONObject().put("action", "tap").put("x", 0.5).put("y", 0.5)))
            assertEquals(listOf("com.example/.Main"), launches)
            assertEquals(2, inputs.size)
            viewport.openWayland(threadId)
            tools.execute(params("key", JSONObject().put("keyCode", 4)))
            assertTrue(viewport.state.value.visibleViewport?.pane is com.ririv.infinity.agentviewport.AgentViewportPane.Wayland)
            viewport.removeThread(threadId)
            assertThrows(IllegalStateException::class.java) {
                runBlocking { tools.execute(params("key", JSONObject().put("keyCode", 4))) }
            }
            assertEquals(3, inputs.size)
        } finally { binding.close() }
    }

    @Test fun staleOrMissingObservationCannotInjectTouch() = runBlocking {
        val viewport = AgentViewportViewModel()
        var injected = 0
        var geometry = AndroidDisplayGeometry("old", AndroidDisplayInfo(7, 1080, 1920))
        val binding = viewport.bindTestDisplay(threadId, object : AndroidDisplayControl {
            override suspend fun geometry() = geometry
            override suspend fun launch(component: String) = Unit
            override suspend fun input(input: AndroidDisplayInput, geometryId: String) { injected++ }
        }, noSnapshot)
        val tools = bridge(viewport) { "data:image/png;base64,AAA" }
        try {
            tools.execute(params("open"))
            val touch = JSONObject().put("action", "tap").put("x", 0.5).put("y", 0.5)
            assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("touch", touch)) } }
            tools.execute(params("screenshot"))
            geometry = AndroidDisplayGeometry("new", AndroidDisplayInfo(7, 1080, 1920))
            assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("touch", touch)) } }
            assertEquals(0, injected)
        } finally { binding.close() }
    }

    @Test fun failedCaptureAndLaunchInvalidateThePreviousObservation() = runBlocking {
        val viewport = AgentViewportViewModel()
        var image: String? = "data:image/png;base64,AAA"
        var injected = 0
        val binding = viewport.bindTestDisplay(threadId, object : AndroidDisplayControl {
            override suspend fun geometry() = AndroidDisplayGeometry("same", AndroidDisplayInfo(7, 1080, 1920))
            override suspend fun launch(component: String) = Unit
            override suspend fun input(input: AndroidDisplayInput, geometryId: String) { injected++ }
        }, noSnapshot)
        val tools = bridge(viewport) { image }
        val touch = JSONObject().put("action", "tap").put("x", 0.5).put("y", 0.5)
        try {
            tools.execute(params("open"))
            tools.execute(params("screenshot"))
            image = null
            assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("screenshot")) } }
            assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("touch", touch)) } }
            image = "data:image/png;base64,AAA"
            tools.execute(params("screenshot"))
            tools.execute(params("launch", JSONObject().put("component", "com.example/.Main")))
            assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("touch", touch)) } }
            tools.execute(params("screenshot"))
            tools.execute(params("touch", touch))
            assertEquals(1, injected)
        } finally { binding.close() }
    }

    @Test fun resizingDuringCaptureDoesNotReturnAnImageWithWrongGeometry(): Unit = runBlocking {
        val viewport = AgentViewportViewModel()
        var geometry = AndroidDisplayGeometry("before", AndroidDisplayInfo(7, 1080, 1920))
        val binding = viewport.bindTestDisplay(threadId, object : AndroidDisplayControl {
            override suspend fun geometry() = geometry
            override suspend fun launch(component: String) = Unit
            override suspend fun input(input: AndroidDisplayInput, geometryId: String) = Unit
        }, noSnapshot)
        val tools = bridge(viewport) {
            geometry = AndroidDisplayGeometry("after", AndroidDisplayInfo(7, 1920, 1080))
            "data:image/png;base64,AAA"
        }
        try {
            tools.execute(params("open"))
            assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("screenshot")) } }
        } finally { binding.close() }
    }

    @Test fun pendingScreenshotCannotReuseThePreviousObservation() = runBlocking {
        val viewport = AgentViewportViewModel()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var waitForCapture = false
        var injected = 0
        val binding = viewport.bindTestDisplay(threadId, object : AndroidDisplayControl {
            override suspend fun geometry() = AndroidDisplayGeometry("same", AndroidDisplayInfo(7, 1080, 1920))
            override suspend fun launch(component: String) = Unit
            override suspend fun input(input: AndroidDisplayInput, geometryId: String) { injected++ }
        }, noSnapshot)
        val tools = bridge(viewport) {
            if (waitForCapture) { started.complete(Unit); finish.await() }
            "data:image/png;base64,AAA"
        }
        val touch = JSONObject().put("action", "tap").put("x", 0.5).put("y", 0.5)
        try {
            tools.execute(params("open"))
            tools.execute(params("screenshot"))
            waitForCapture = true
            val pending = async { tools.execute(params("screenshot")) }
            started.await()
            assertThrows(IllegalStateException::class.java) { runBlocking { tools.execute(params("touch", touch)) } }
            finish.complete(Unit)
            pending.await()
            tools.execute(params("touch", touch))
            assertEquals(1, injected)
        } finally { finish.complete(Unit); binding.close() }
    }
}
