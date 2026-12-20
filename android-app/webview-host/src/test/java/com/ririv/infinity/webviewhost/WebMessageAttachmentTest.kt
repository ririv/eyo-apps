package com.ririv.infinity.webviewhost

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WebMessageAttachmentTest {
    @Test
    fun `同一宿主和来源复用现有端口`() {
        val target = Any()
        val attachment = WebMessageAttachment.Attached(
            target,
            "https://appassets.androidplatform.net",
            Any(),
        )

        assertFalse(attachment.requiresAttachment(target, "https://appassets.androidplatform.net"))
    }

    @Test
    fun `宿主或来源变化时建立新端口`() {
        val target = Any()
        val attachment = WebMessageAttachment.Attached(
            target,
            "https://appassets.androidplatform.net",
            Any(),
        )

        assertTrue(attachment.requiresAttachment(Any(), "https://appassets.androidplatform.net"))
        assertTrue(attachment.requiresAttachment(target, "https://example.com"))
    }

    @Test
    fun `断开状态必须建立端口`() {
        val attachment: WebMessageAttachment<Any, Any> = WebMessageAttachment.Detached

        assertTrue(attachment.requiresAttachment(Any(), "https://appassets.androidplatform.net"))
    }

    @Test
    fun `排队消息只能使用创建任务时的当前连接`() {
        val firstPort = Any()
        val pending = WebMessageAttachment.Attached(
            Any(),
            "https://appassets.androidplatform.net",
            firstPort,
        )

        assertSame(firstPort, pending.portIfCurrent(pending))

        val replacement = WebMessageAttachment.Attached(
            Any(),
            "https://appassets.androidplatform.net",
            Any(),
        )
        assertNull(replacement.portIfCurrent(pending))
        assertNull(WebMessageAttachment.Detached.portIfCurrent(pending))
    }
}
