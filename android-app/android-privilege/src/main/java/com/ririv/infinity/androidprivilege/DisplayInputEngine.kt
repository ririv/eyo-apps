package com.ririv.infinity.androidprivilege

import com.ririv.infinity.virtualdisplay.*
import java.io.Closeable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Android 注入端口；测试不需要取得系统输入权限。 */
internal interface DisplayInputSink : Closeable {
    fun touch(event: AndroidTouchEvent)
    fun key(code: Int)
}

/** 同一显示会话的输入所有权；用户实时流与 Agent 操作仅在最终注入处汇合。 */
internal class DisplayInputEngine(
    private val sink: DisplayInputSink,
    private val now: () -> Long,
    private val pause: (Long) -> Unit = Thread::sleep,
    private val worker: ExecutorService = Executors.newSingleThreadExecutor(),
) : AndroidInputSession {
    private class Ticket(val id: AndroidAgentOperationId) {
        val result = CompletableFuture<AndroidAgentInputStatus>()
    }
    private sealed interface Owner {
        data object Idle : Owner
        data object User : Owner
        data class Agent(val ticket: Ticket) : Owner
        data object Failed : Owner
        data object Closed : Owner
    }
    // 操作结果与手势所有权生命周期不同：用户接管后，仍需让 Agent 取得中断结果。
    private sealed interface Operation {
        data object Empty : Operation
        data class Held(val ticket: Ticket) : Operation
    }
    private var owner: Owner = Owner.Idle
    private var operation: Operation = Operation.Empty
    private var nextId = 0L

    @Synchronized override fun exchange(request: AndroidInputRequest): AndroidInputReply = try {
        check(owner != Owner.Closed) { "副屏输入会话已关闭" }
        when (request) {
            is AndroidInputRequest.User -> { user(request.event); AndroidInputReply.Accepted }
            is AndroidInputRequest.StartAgent -> start(request.input)
            is AndroidInputRequest.PollAgent -> {
                val ticket = (operation as? Operation.Held)?.ticket
                check(ticket?.id == request.id) { "Agent 输入操作已失效" }
                val result = requireNotNull(ticket).result.getNow(AndroidAgentInputStatus.Running)
                if (result != AndroidAgentInputStatus.Running) operation = Operation.Empty
                AndroidInputReply.Status(result)
            }
            is AndroidInputRequest.CancelAgent -> {
                val ticket = (operation as? Operation.Held)?.ticket
                if (ticket?.id == request.id) {
                    interrupt(ticket)
                    operation = Operation.Empty
                }
                // 取消已完成操作是幂等的，绝不能取消随后开始的用户或 Agent 手势。
                AndroidInputReply.Accepted
            }
        }
    } catch (error: Exception) {
        AndroidInputReply.Rejected(error.message ?: error.javaClass.simpleName)
    }

    private fun interrupt(ticket: Ticket) {
        if ((owner as? Owner.Agent)?.ticket === ticket) {
            sink.touch(AndroidTouchEvent.Cancel(now()))
            owner = Owner.Idle
        }
        ticket.result.complete(AndroidAgentInputStatus.Interrupted)
    }

    private fun user(event: AndroidTouchEvent) {
        when (event) {
            is AndroidTouchEvent.Down -> {
                (owner as? Owner.Agent)?.ticket?.let(::interrupt)
                check(owner == Owner.Idle) { "用户上一个触摸尚未结束" }
                owner = Owner.User
                sink.touch(event)
            }
            is AndroidTouchEvent.Continuation -> {
                check(owner == Owner.User) { "用户触摸尚未按下或已经取消" }
                sink.touch(event)
                if (event is AndroidTouchEvent.Up) owner = Owner.Idle
            }
            is AndroidTouchEvent.Cancel -> if (owner == Owner.User) {
                sink.touch(event)
                owner = Owner.Idle
            }
        }
    }

    private fun start(input: AndroidDisplayInput): AndroidInputReply.Started {
        check(owner == Owner.Idle) { "用户正在触摸副屏或已有 Agent 操作，请稍后再试" }
        check(operation == Operation.Empty) { "上一个 Agent 输入结果尚未取回" }
        val ticket = Ticket(AndroidAgentOperationId(Math.incrementExact(nextId)))
        nextId = ticket.id.value
        owner = Owner.Agent(ticket)
        operation = Operation.Held(ticket)
        try { worker.execute { execute(ticket, input) } }
        catch (error: Exception) { owner = Owner.Idle; operation = Operation.Empty; throw error }
        return AndroidInputReply.Started(ticket.id)
    }

    @Synchronized private fun step(ticket: Ticket, event: AndroidTouchEvent): Boolean {
        if ((owner as? Owner.Agent)?.ticket !== ticket) return false
        sink.touch(event)
        if (event is AndroidTouchEvent.Up) {
            owner = Owner.Idle
            ticket.result.complete(AndroidAgentInputStatus.Completed)
        }
        return true
    }

    private fun execute(ticket: Ticket, input: AndroidDisplayInput) {
        try {
            when (input) {
                is AndroidDisplayInput.Tap -> {
                    if (step(ticket, AndroidTouchEvent.Down(input.point, now())))
                        step(ticket, AndroidTouchEvent.Up(input.point, now()))
                }
                is AndroidDisplayInput.Swipe -> {
                    val start = now()
                    if (!step(ticket, AndroidTouchEvent.Down(input.from, start))) return
                    var elapsed = 0L
                    while (elapsed < input.durationMs) {
                        pause(minOf(16L, input.durationMs - elapsed))
                        val time = now()
                        elapsed = (time - start).coerceAtMost(input.durationMs.toLong())
                        val fraction = elapsed.toFloat() / input.durationMs
                        val point = AndroidDisplayPoint(
                            input.from.x + (input.to.x - input.from.x) * fraction,
                            input.from.y + (input.to.y - input.from.y) * fraction,
                        )
                        if (!step(ticket, AndroidTouchEvent.Move(point, time))) return
                    }
                    step(ticket, AndroidTouchEvent.Up(input.to, now()))
                }
                is AndroidDisplayInput.Key -> synchronized(this) {
                    if ((owner as? Owner.Agent)?.ticket !== ticket) return
                    sink.key(input.keyCode)
                    owner = Owner.Idle
                    ticket.result.complete(AndroidAgentInputStatus.Completed)
                }
            }
        } catch (error: Exception) {
            synchronized(this) {
                if ((owner as? Owner.Agent)?.ticket === ticket) {
                    val failed = try {
                        sink.touch(AndroidTouchEvent.Cancel(now()))
                        owner = Owner.Idle
                        AndroidAgentInputStatus.Failed(error.message ?: error.javaClass.simpleName)
                    } catch (cancelError: Exception) {
                        owner = Owner.Failed
                        AndroidAgentInputStatus.SessionFailed("输入失败且无法取消：${cancelError.message}；本次输入通道已失效")
                    }
                    ticket.result.complete(failed)
                }
            }
        }
    }

    @Synchronized override fun close() {
        if (owner == Owner.Closed) return
        owner = Owner.Closed
        (operation as? Operation.Held)?.ticket?.result?.complete(AndroidAgentInputStatus.Interrupted)
        operation = Operation.Empty
        worker.shutdownNow()
        sink.close()
    }
}
