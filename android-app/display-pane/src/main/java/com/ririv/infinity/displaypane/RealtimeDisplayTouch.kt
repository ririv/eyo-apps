package com.ririv.infinity.displaypane

import com.ririv.infinity.virtualdisplay.AndroidDisplayGeometry
import com.ririv.infinity.virtualdisplay.AndroidTouchEvent
import com.ririv.infinity.virtualdisplay.AndroidTouchQueue
import com.ririv.infinity.virtualdisplay.AndroidInputSession
import com.ririv.infinity.virtualdisplay.AndroidInputRequest
import com.ririv.infinity.virtualdisplay.AndroidInputReply
import com.ririv.infinity.virtualdisplay.request
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/** 主线程只提交事件，阻塞式 ADB/Binder 传输在唯一后台消费者中执行。 */
internal class RealtimeDisplayTouch(
    private val scope: CoroutineScope,
    private val open: (AndroidDisplayGeometry) -> AndroidInputSession,
    private val isCurrent: (AndroidDisplayGeometry) -> Boolean,
    private val onError: (Exception) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private class Pipe(val geometry: AndroidDisplayGeometry) {
        val queue = AndroidTouchQueue()
        val signal = Channel<Unit>(Channel.CONFLATED)
        val session = AtomicReference<AndroidInputSession?>(null)
        val ready = CompletableDeferred<Unit>()
    }
    private sealed interface State {
        data object Stopped : State
        data class Running(val pipe: Pipe, val job: Job) : State
    }
    private var state: State = State.Stopped

    fun prepare(geometry: AndroidDisplayGeometry) {
        val before = state
        if (before is State.Running && before.pipe.geometry == geometry && before.job.isActive) return
        stop()
        val pipe = Pipe(geometry)
        val job = scope.launch(io, start = CoroutineStart.LAZY) {
            try {
                runInterruptible { pipe.session.set(open(geometry)) }
                check(isCurrent(geometry)) { "副屏尺寸已变化，实时输入准备已取消" }
                pipe.ready.complete(Unit)
                for (wake in pipe.signal) {
                    while (true) {
                        val event = pipe.queue.poll() ?: break
                        check(isCurrent(geometry)) { "副屏尺寸已变化，手势已取消" }
                        runInterruptible {
                            check(checkNotNull(pipe.session.get()).request(AndroidInputRequest.User(event)) == AndroidInputReply.Accepted) {
                                "副屏输入响应类型错误"
                            }
                        }
                    }
                }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                pipe.ready.completeExceptionally(error)
                withContext(Dispatchers.Main.immediate) {
                    if ((state as? State.Running)?.pipe === pipe) onError(error)
                }
            } finally {
                pipe.ready.cancel()
                withContext(NonCancellable + io) {
                    try { pipe.session.getAndSet(null)?.close() }
                    catch (error: Exception) {
                        withContext(Dispatchers.Main.immediate) { onError(error) }
                    }
                }
            }
        }
        state = State.Running(pipe, job)
        job.start()
    }

    suspend fun awaitReady(geometry: AndroidDisplayGeometry): AndroidInputSession {
        prepare(geometry)
        val running = state as State.Running
        running.pipe.ready.await()
        check(state === running && running.job.isActive && isCurrent(geometry)) {
            "副屏实时输入在准备期间已失效"
        }
        return checkNotNull(running.pipe.session.get())
    }

    fun send(event: AndroidTouchEvent) {
        val running = state as? State.Running ?: error("副屏实时输入尚未就绪")
        check(running.job.isActive) { "副屏实时输入已断开，请重新触摸" }
        try { running.pipe.queue.offer(event) }
        catch (error: Exception) { stop(); throw error }
        running.pipe.signal.trySend(Unit).getOrThrow()
    }

    fun stop() {
        val before = state
        state = State.Stopped
        if (before is State.Running) {
            before.pipe.ready.cancel()
            before.pipe.signal.close()
            before.job.cancel()
        }
    }
}
