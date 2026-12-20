package com.ririv.infinity.displaytools

import android.graphics.Bitmap
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ViewportSnapshotCaptureTest {
    @Test
    fun `截图入口等待当前副屏返回`() = runBlocking {
        val snapshots = ViewportSnapshotCapture()
        val thread = AgentViewportThreadId("thread")
        assertNull(snapshots.capture(thread))
        snapshots.setProvider { id, _ ->
            assertEquals(thread, id)
            false
        }
        assertNull(snapshots.capture(thread))

        lateinit var captured: (Bitmap?) -> Unit
        snapshots.setProvider { id, callback ->
            assertEquals(thread, id)
            captured = callback
            true
        }
        val response = async(start = CoroutineStart.UNDISPATCHED) { snapshots.capture(thread) }
        assertFalse(response.isCompleted)
        captured(null)
        assertNull(response.await())
    }
}
