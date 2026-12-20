package com.ririv.infinity.termux

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Test

class TermuxX11WindowEventProtocolTest {
    @Test
    fun readsCompleteWindowSnapshot() {
        val owner = TermuxX11WindowEventProtocol.encodeIdentity("thread-1")
        val process = TermuxX11WindowEventProtocol.encodeIdentity("process-1")
        val title = TermuxX11WindowEventProtocol.encodeIdentity("Example - Chromium")
        val reader = StringReader(
            "${TermuxX11WindowEventProtocol.MAGIC}\n" +
                "1\n" +
                "0x400003\t21715\t$owner\t$process\t$title\n",
        ).buffered()

        assertEquals(
            listOf(
                TermuxX11WindowEvent(
                    windowId = 0x400003,
                    platformPid = 21715,
                    ownerThreadId = "thread-1",
                    processId = "process-1",
                    title = "Example - Chromium",
                ),
            ),
            TermuxX11WindowEventProtocol.readSnapshot(reader),
        )
    }

    @Test
    fun readsWindowRemovalAsEmptySnapshot() {
        val reader = StringReader(
            "${TermuxX11WindowEventProtocol.MAGIC}\n0\n",
        ).buffered()

        assertEquals(emptyList<TermuxX11WindowEvent>(), TermuxX11WindowEventProtocol.readSnapshot(reader))
    }
}
