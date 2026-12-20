package com.ririv.infinity.androidviewinput

import android.view.MotionEvent
import android.view.InputDevice
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ViewEventCoordinatesInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun topRightHalfScaleMapsBackToFullContent() = instrumentation.runOnMainSync {
        val root = FrameLayout(instrumentation.targetContext)
        val source = View(root.context)
        val target = View(root.context)
        root.addView(source)
        root.addView(target)
        root.layout(0, 0, 1280, 2800)
        source.layout(0, 0, 1280, 2800)
        target.layout(0, 0, 1280, 2800)
        target.pivotX = 0f
        target.pivotY = 0f
        target.scaleX = 0.5f
        target.scaleY = 0.5f
        target.translationX = 640f
        val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 960f, 700f, 0)
        try {
            val mapped = requireNotNull(ViewEventCoordinates.transform(event, source, target))
            try {
                assertEquals(640f, mapped.x, 0.001f)
                assertEquals(1400f, mapped.y, 0.001f)
                assertEquals(960f, event.x, 0f)
            } finally { mapped.recycle() }
        } finally { event.recycle() }
    }

    @Test fun ancestorScrollIsIncludedInTheCoordinateChain() = instrumentation.runOnMainSync {
        val root = FrameLayout(instrumentation.targetContext)
        val parent = FrameLayout(root.context)
        val source = View(root.context)
        val target = View(root.context)
        root.addView(parent)
        parent.addView(source)
        root.addView(target)
        root.layout(0, 0, 1000, 1000)
        parent.layout(100, 200, 600, 700)
        source.layout(30, 40, 330, 340)
        target.layout(0, 0, 1000, 1000)
        parent.scrollTo(10, 20)
        val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 20f, 30f, 0)
        try {
            val mapped = requireNotNull(ViewEventCoordinates.transform(event, source, target))
            try {
                assertEquals(140f, mapped.x, 0.001f)
                assertEquals(250f, mapped.y, 0.001f)
            } finally { mapped.recycle() }
        } finally { event.recycle() }
    }

    @Test fun rotationIsInvertedRatherThanTreatedAsAnOffset() = instrumentation.runOnMainSync {
        val root = FrameLayout(instrumentation.targetContext)
        val source = View(root.context)
        val target = View(root.context)
        root.addView(source)
        root.addView(target)
        root.layout(0, 0, 1000, 1000)
        source.layout(0, 0, 1000, 1000)
        target.layout(300, 100, 500, 200)
        target.pivotX = 0f
        target.pivotY = 0f
        target.rotation = 90f
        val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 280f, 140f, 0)
        try {
            val mapped = requireNotNull(ViewEventCoordinates.transform(event, source, target))
            try {
                assertEquals(40f, mapped.x, 0.001f)
                assertEquals(20f, mapped.y, 0.001f)
            } finally { mapped.recycle() }
        } finally { event.recycle() }
    }

    @Test fun everyPointerKeepsItsIdentityAndGetsTheSameInverseTransform() = instrumentation.runOnMainSync {
        val root = FrameLayout(instrumentation.targetContext)
        val source = View(root.context)
        val target = View(root.context)
        root.addView(source)
        root.addView(target)
        root.layout(0, 0, 1280, 2800)
        source.layout(0, 0, 1280, 2800)
        target.layout(0, 0, 1280, 2800)
        target.pivotX = 0f
        target.pivotY = 0f
        target.translationX = 640f
        target.scaleX = 0.5f
        target.scaleY = 0.5f
        val properties = arrayOf(3, 8).map { id -> MotionEvent.PointerProperties().apply {
            this.id = id
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }.toTypedArray()
        val coords = arrayOf(960f to 700f, 800f to 350f).map { (x, y) -> MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
        } }.toTypedArray()
        val event = MotionEvent.obtain(0, 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            val mapped = requireNotNull(ViewEventCoordinates.transform(event, source, target))
            try {
                assertEquals(3, mapped.getPointerId(0))
                assertEquals(8, mapped.getPointerId(1))
                assertEquals(1, mapped.actionIndex)
                assertEquals(640f, mapped.getX(0), 0.001f)
                assertEquals(1400f, mapped.getY(0), 0.001f)
                assertEquals(320f, mapped.getX(1), 0.001f)
                assertEquals(700f, mapped.getY(1), 0.001f)
            } finally { mapped.recycle() }
        } finally { event.recycle() }
    }

    @Test fun zeroScaleDoesNotInventATouchPosition() = instrumentation.runOnMainSync {
        val root = FrameLayout(instrumentation.targetContext)
        val source = View(root.context)
        val target = View(root.context)
        root.addView(source)
        root.addView(target)
        target.scaleX = 0f
        val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 100f, 100f, 0)
        try { assertNull(ViewEventCoordinates.transform(event, source, target)) }
        finally { event.recycle() }
    }
}
