package com.ririv.infinity.virtualdisplay

import org.junit.Assert.*
import org.junit.Test

class AndroidInputProtocolTest {
    private val point = AndroidDisplayPoint(0.5f, 0.75f)
    private val id = AndroidAgentOperationId(7)

    @Test fun completeCommandsAndOperationIdsRoundTripWithoutLosingSemantics() {
        val requests = listOf(
            AndroidInputRequest.StartAgent(AndroidDisplayInput.Tap(point)),
            AndroidInputRequest.StartAgent(AndroidDisplayInput.Swipe(point, AndroidDisplayPoint(1f, 0f), 5000)),
            AndroidInputRequest.StartAgent(AndroidDisplayInput.Key(4)),
            AndroidInputRequest.PollAgent(id), AndroidInputRequest.CancelAgent(id),
        )
        requests.forEach { assertEquals(it, AndroidInputProtocol.decodeRequest(AndroidInputProtocol.encode(it))) }
    }

    @Test fun repliesDistinguishAcceptanceCompletionInterruptionAndFailure() {
        val replies = listOf(AndroidInputReply.Accepted, AndroidInputReply.Started(id),
            AndroidInputReply.Status(AndroidAgentInputStatus.Running),
            AndroidInputReply.Status(AndroidAgentInputStatus.Completed),
            AndroidInputReply.Status(AndroidAgentInputStatus.Interrupted),
            AndroidInputReply.Status(AndroidAgentInputStatus.Failed("系统拒绝")),
            AndroidInputReply.Status(AndroidAgentInputStatus.SessionFailed("输入通道失效")),
            AndroidInputReply.Rejected("用户正在触摸"))
        replies.forEach { assertEquals(it, AndroidInputProtocol.decodeReply(AndroidInputProtocol.encode(it))) }
    }

    @Test fun packetsRejectUnknownTagsTrailingBytesAndTruncation() {
        assertThrows(IllegalStateException::class.java) { AndroidInputProtocol.decodeRequest(byteArrayOf(99)) }
        val packet = AndroidInputProtocol.encode(AndroidInputRequest.StartAgent(AndroidDisplayInput.Tap(point)))
        assertThrows(IllegalStateException::class.java) { AndroidInputProtocol.decodeRequest(packet + 0) }
        assertThrows(java.io.EOFException::class.java) { AndroidInputProtocol.decodeRequest(packet.copyOf(2)) }
        assertThrows(IllegalArgumentException::class.java) { AndroidInputProtocol.decodeRequest(ByteArray(4097)) }
    }
}
