package com.ririv.infinity.androidviewinput

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ViewTouchDispatcherInstrumentedTest {
    @Test
    fun queuedSequencesAreDeliveredWithoutInterleaving() {
        val actions = Collections.synchronizedList(mutableListOf<Int>())
        val target = object : View(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                actions += event.actionMasked
                return true
            }
        }
        val completion = CountDownLatch(2)
        val dispatcher = ViewTouchDispatcher(Handler(Looper.getMainLooper()), targetProvider = { target })

        dispatcher.dispatch(TouchSequences.longPress(10f, 20f, durationMillis = 50L)) {
            completion.countDown()
        }
        dispatcher.dispatch(TouchSequences.tap(30f, 40f)) {
            completion.countDown()
        }

        assertTrue("触摸序列未在期限内完成", completion.await(2, TimeUnit.SECONDS))
        assertEquals(
            listOf(
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_UP,
            ),
            actions,
        )
    }

    @Test
    fun arbitraryMultiTouchFramesKeepPointerIdentity() {
        val observedActions = Collections.synchronizedList(mutableListOf<Pair<Int, List<Int>>>())
        val target = object : View(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                observedActions += event.actionMasked to List(event.pointerCount, event::getPointerId)
                return true
            }
        }
        val first = TouchContact(id = 3, x = 10f, y = 20f)
        val second = TouchContact(id = 8, x = 30f, y = 40f)
        val sequence = TouchSequence(
            listOf(
                TouchFrame.Down(0L, first),
                TouchFrame.PointerDown(5L, listOf(first, second), changedPointerId = 8),
                TouchFrame.Move(10L, listOf(first.copy(x = 15f), second.copy(x = 35f))),
                TouchFrame.PointerUp(15L, listOf(first, second), changedPointerId = 3),
                TouchFrame.Up(20L, second),
            ),
        )
        val completion = CountDownLatch(1)

        ViewTouchDispatcher(Handler(Looper.getMainLooper()), targetProvider = { target }).dispatch(sequence) {
            completion.countDown()
        }

        assertTrue("多指触摸序列未在期限内完成", completion.await(2, TimeUnit.SECONDS))
        assertEquals(
            listOf(
                MotionEvent.ACTION_DOWN to listOf(3),
                MotionEvent.ACTION_POINTER_DOWN to listOf(3, 8),
                MotionEvent.ACTION_MOVE to listOf(3, 8),
                MotionEvent.ACTION_POINTER_UP to listOf(3, 8),
                MotionEvent.ACTION_UP to listOf(8),
            ),
            observedActions,
        )
    }
}
