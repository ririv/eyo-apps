package com.ririv.infinity.virtualdisplay

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.OutputStream
import org.junit.Assert.*
import org.junit.Test

class AndroidTouchEventTest {
    private val point = AndroidDisplayPoint(0.25f, 0.75f)

    @Test fun protocolPreservesPointsPhasesAndDeviceUptime() {
        val first = AndroidTouchContact(3, point, pressure = 0.75f, size = 0.03f)
        val second = AndroidTouchContact(8, AndroidDisplayPoint(0.6f, 0.3f))
        val contacts = listOf(first, second)
        val events = listOf(
            AndroidTouchEvent.Down(first, 10),
            AndroidTouchEvent.PointerDown(contacts, second.id, 20),
            AndroidTouchEvent.Move(contacts.reversed(), 30),
            AndroidTouchEvent.PointerUp(contacts, first.id, 40),
            AndroidTouchEvent.Up(second, 50),
            AndroidTouchEvent.Cancel(60),
        )
        val bytes = ByteArrayOutputStream()
        events.forEach { bytes.write(AndroidInputProtocol.encode(AndroidInputRequest.User(it))) }
        val input = DataInputStream(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(events.map(AndroidInputRequest::User), events.map { AndroidInputProtocol.readRequest(input) })
        assertEquals(0, input.available())
    }

    @Test fun eachFrameUsesOneTransportWrite() {
        var writes = 0
        val output = object : OutputStream() {
            override fun write(b: Int) { error("不能逐字节发送 ADB 数据") }
            override fun write(b: ByteArray, off: Int, len: Int) { writes++ }
        }
        DataOutputStream(output).write(AndroidInputProtocol.encode(AndroidInputRequest.User(AndroidTouchEvent.Move(point, 20))))
        assertEquals(1, writes)
    }

    @Test fun movesAreConflatedWithoutLosingGestureBoundaries() {
        val queue = AndroidTouchQueue()
        val down = AndroidTouchEvent.Down(point, 1)
        val up = AndroidTouchEvent.Up(point, 10002)
        queue.offer(down)
        repeat(10000) { queue.offer(AndroidTouchEvent.Move(point, it + 2L)) }
        queue.offer(up)
        queue.offer(AndroidTouchEvent.Down(point, 10003))
        queue.offer(AndroidTouchEvent.Cancel(10004))
        assertEquals(down, queue.poll())
        assertEquals(AndroidTouchEvent.Move(point, 10001), queue.poll())
        assertEquals(up, queue.poll())
        assertEquals(AndroidTouchEvent.Down(point, 10003), queue.poll())
        assertEquals(AndroidTouchEvent.Cancel(10004), queue.poll())
        assertNull(queue.poll())
    }

    @Test fun queuedTapBurstsHaveABoundedLimit() {
        val queue = AndroidTouchQueue()
        repeat(16) { queue.offer(AndroidTouchEvent.Down(point, it * 2L)); queue.offer(AndroidTouchEvent.Up(point, it * 2L + 1)) }
        assertThrows(IllegalStateException::class.java) { queue.offer(AndroidTouchEvent.Down(point, 33)) }
    }

    @Test fun pointerChangesSeparateMoveCoalescing() {
        val a = AndroidTouchContact(2, point)
        val b = AndroidTouchContact(7, AndroidDisplayPoint(0.5f, 0.5f))
        val queue = AndroidTouchQueue()
        val before = AndroidTouchEvent.Move(listOf(a), 2)
        val down = AndroidTouchEvent.PointerDown(listOf(a, b), b.id, 3)
        val last = AndroidTouchEvent.Move(listOf(a, b.copy(point = AndroidDisplayPoint(0.9f, 0.6f))), 5)
        val up = AndroidTouchEvent.PointerUp(last.contacts, a.id, 6)
        queue.offer(before)
        queue.offer(down)
        queue.offer(AndroidTouchEvent.Move(down.contacts, 4))
        queue.offer(last)
        queue.offer(up)

        assertEquals(listOf(before, down, last, up), List(4) { queue.poll() })
        assertNull(queue.poll())
    }
}
