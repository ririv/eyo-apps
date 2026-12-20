package com.ririv.infinity.virtualdisplay

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream

/** 用户事件和 Agent 完整操作共享连接，但不混用调度语义。 */
interface AndroidInputSession : Closeable {
    fun exchange(request: AndroidInputRequest): AndroidInputReply
}

@JvmInline
value class AndroidAgentOperationId(val value: Long) {
    init { require(value > 0) { "输入操作身份无效" } }
}

sealed interface AndroidInputRequest {
    data class User(val event: AndroidTouchEvent) : AndroidInputRequest
    data class StartAgent(val input: AndroidDisplayInput) : AndroidInputRequest
    data class PollAgent(val id: AndroidAgentOperationId) : AndroidInputRequest
    data class CancelAgent(val id: AndroidAgentOperationId) : AndroidInputRequest
}

sealed interface AndroidAgentInputStatus {
    data object Running : AndroidAgentInputStatus
    data object Completed : AndroidAgentInputStatus
    data object Interrupted : AndroidAgentInputStatus
    data class Failed(val message: String) : AndroidAgentInputStatus
    data class SessionFailed(val message: String) : AndroidAgentInputStatus
}

sealed interface AndroidInputReply {
    data object Accepted : AndroidInputReply
    data class Started(val id: AndroidAgentOperationId) : AndroidInputReply
    data class Status(val value: AndroidAgentInputStatus) : AndroidInputReply
    data class Rejected(val message: String) : AndroidInputReply
}

fun AndroidInputSession.request(request: AndroidInputRequest): AndroidInputReply =
    when (val reply = exchange(request)) {
        is AndroidInputReply.Rejected -> error(reply.message)
        else -> reply
    }

/** 有界二进制输入协议；ADB 连续流和 Binder 报文采用同一份类型化编解码。 */
object AndroidInputProtocol {
    const val MAGIC = 0x49444934
    private const val MAX_PACKET_SIZE = 4096

    private fun frame(block: (DataOutputStream) -> Unit): ByteArray = ByteArrayOutputStream().use { bytes ->
        block(DataOutputStream(bytes))
        bytes.toByteArray().also { check(it.size <= MAX_PACKET_SIZE) }
    }

    fun encode(request: AndroidInputRequest): ByteArray = frame { out ->
        fun point(value: AndroidDisplayPoint) { out.writeFloat(value.x); out.writeFloat(value.y) }
        fun contact(value: AndroidTouchContact) {
            out.writeByte(value.id)
            point(value.point)
            out.writeFloat(value.pressure)
            out.writeFloat(value.size)
        }
        fun contacts(values: List<AndroidTouchContact>) {
            require(values.size in 1..MAX_ANDROID_TOUCH_CONTACTS) { "触点数量无效" }
            out.writeByte(values.size)
            values.forEach(::contact)
        }
        when (request) {
            is AndroidInputRequest.User -> {
                val event = request.event
                out.writeByte(when (event) {
                    is AndroidTouchEvent.Down -> 0
                    is AndroidTouchEvent.Move -> 1
                    is AndroidTouchEvent.Up -> 2
                    is AndroidTouchEvent.Cancel -> 3
                    is AndroidTouchEvent.PointerDown -> 9
                    is AndroidTouchEvent.PointerUp -> 10
                })
                out.writeLong(event.time)
                when (event) {
                    is AndroidTouchEvent.Down -> contact(event.contact)
                    is AndroidTouchEvent.Move -> contacts(event.contacts)
                    is AndroidTouchEvent.Up -> contact(event.contact)
                    is AndroidTouchEvent.PointerDown -> {
                        out.writeInt(event.changedId)
                        contacts(event.contacts)
                    }
                    is AndroidTouchEvent.PointerUp -> {
                        out.writeInt(event.changedId)
                        contacts(event.contacts)
                    }
                    is AndroidTouchEvent.Cancel -> Unit
                }
            }
            is AndroidInputRequest.StartAgent -> when (val input = request.input) {
                is AndroidDisplayInput.Tap -> { out.writeByte(4); point(input.point) }
                is AndroidDisplayInput.Swipe -> { out.writeByte(5); point(input.from); point(input.to); out.writeInt(input.durationMs) }
                is AndroidDisplayInput.Key -> { out.writeByte(6); out.writeInt(input.keyCode) }
            }
            is AndroidInputRequest.PollAgent -> { out.writeByte(7); out.writeLong(request.id.value) }
            is AndroidInputRequest.CancelAgent -> { out.writeByte(8); out.writeLong(request.id.value) }
        }
    }

    fun readRequest(input: DataInputStream): AndroidInputRequest {
        fun point() = AndroidDisplayPoint(input.readFloat(), input.readFloat())
        val action = input.readUnsignedByte()
        return if (action in 0..3 || action == 9 || action == 10) {
            fun contact() = AndroidTouchContact(input.readUnsignedByte(), point(), input.readFloat(), input.readFloat())
            fun contacts(): List<AndroidTouchContact> {
                val count = input.readUnsignedByte()
                require(count in 1..MAX_ANDROID_TOUCH_CONTACTS) { "触点数量无效" }
                return List(count) { contact() }
            }
            val time = input.readLong()
            require(time >= 0) { "触摸时间无效" }
            AndroidInputRequest.User(when (action) {
                0 -> AndroidTouchEvent.Down(contact(), time)
                1 -> AndroidTouchEvent.Move(contacts(), time)
                2 -> AndroidTouchEvent.Up(contact(), time)
                3 -> AndroidTouchEvent.Cancel(time)
                9 -> {
                    val changedId = input.readInt()
                    AndroidTouchEvent.PointerDown(contacts(), changedId, time)
                }
                10 -> {
                    val changedId = input.readInt()
                    AndroidTouchEvent.PointerUp(contacts(), changedId, time)
                }
                else -> error("不支持的副屏触摸报文")
            })
        } else when (action) {
            4 -> AndroidInputRequest.StartAgent(AndroidDisplayInput.Tap(point()))
            5 -> AndroidInputRequest.StartAgent(AndroidDisplayInput.Swipe(point(), point(), input.readInt()))
            6 -> AndroidInputRequest.StartAgent(AndroidDisplayInput.Key(input.readInt()))
            7 -> AndroidInputRequest.PollAgent(AndroidAgentOperationId(input.readLong()))
            8 -> AndroidInputRequest.CancelAgent(AndroidAgentOperationId(input.readLong()))
            else -> error("不支持的副屏输入报文")
        }
    }

    fun encode(reply: AndroidInputReply): ByteArray = frame { out ->
        when (reply) {
            is AndroidInputReply.Rejected -> { out.writeByte(0); out.writeUTF(reply.message.take(1024)) }
            AndroidInputReply.Accepted -> out.writeByte(1)
            is AndroidInputReply.Started -> { out.writeByte(2); out.writeLong(reply.id.value) }
            is AndroidInputReply.Status -> {
                out.writeByte(3)
                when (val status = reply.value) {
                    AndroidAgentInputStatus.Running -> out.writeByte(0)
                    AndroidAgentInputStatus.Completed -> out.writeByte(1)
                    AndroidAgentInputStatus.Interrupted -> out.writeByte(2)
                    is AndroidAgentInputStatus.Failed -> { out.writeByte(3); out.writeUTF(status.message.take(1024)) }
                    is AndroidAgentInputStatus.SessionFailed -> { out.writeByte(4); out.writeUTF(status.message.take(1024)) }
                }
            }
        }
    }

    fun readReply(input: DataInputStream): AndroidInputReply = when (input.readUnsignedByte()) {
        0 -> AndroidInputReply.Rejected(input.readUTF())
        1 -> AndroidInputReply.Accepted
        2 -> AndroidInputReply.Started(AndroidAgentOperationId(input.readLong()))
        3 -> AndroidInputReply.Status(when (input.readUnsignedByte()) {
            0 -> AndroidAgentInputStatus.Running
            1 -> AndroidAgentInputStatus.Completed
            2 -> AndroidAgentInputStatus.Interrupted
            3 -> AndroidAgentInputStatus.Failed(input.readUTF())
            4 -> AndroidAgentInputStatus.SessionFailed(input.readUTF())
            else -> error("不支持的副屏输入状态")
        })
        else -> error("不支持的副屏输入响应")
    }

    private fun <T> decode(bytes: ByteArray, read: (DataInputStream) -> T): T {
        require(bytes.size in 1..MAX_PACKET_SIZE) { "副屏输入报文尺寸无效" }
        return DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            read(input).also { check(input.available() == 0) { "副屏输入报文含多余数据" } }
        }
    }
    fun decodeRequest(bytes: ByteArray) = decode(bytes, ::readRequest)
    fun decodeReply(bytes: ByteArray) = decode(bytes, ::readReply)
}
