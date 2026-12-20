package com.ririv.infinity.virtualdisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 通道已经不可继续使用，不得把它混同于一次操作失败或用户接管。 */
class AndroidInputSessionFailure(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** 一次发送完整指令；轨迹由特权端生成，主机只等待有界结果，不逐 MOVE 往返。 */
suspend fun executeAndroidAgentInput(
    session: AndroidInputSession,
    input: AndroidDisplayInput,
    io: CoroutineDispatcher = Dispatchers.IO,
    onAccepted: () -> Unit = {},
) {
    val caller = currentCoroutineContext()
    // 接收操作身份和释放它是一个不可丢失的事务；取消在轮询边界显式检查。
    withContext(NonCancellable) {
        caller.ensureActive()
        val started = runInterruptible(io) {
            session.request(AndroidInputRequest.StartAgent(input)) as? AndroidInputReply.Started
                ?: error("副屏操作响应类型错误")
        }
        val result = runCatching {
            caller.ensureActive()
            onAccepted()
            val duration = if (input is AndroidDisplayInput.Swipe) input.durationMs else 0
            withTimeout(duration + 3000L) {
                while (true) {
                    caller.ensureActive()
                    val status = runInterruptible(io) {
                        session.request(AndroidInputRequest.PollAgent(started.id)) as? AndroidInputReply.Status
                            ?: error("副屏操作状态类型错误")
                    }
                    when (val value = status.value) {
                        AndroidAgentInputStatus.Running -> delay(32)
                        AndroidAgentInputStatus.Completed -> break
                        AndroidAgentInputStatus.Interrupted -> error("Agent 手势已被用户接管或取消")
                        is AndroidAgentInputStatus.Failed -> error(value.message)
                        is AndroidAgentInputStatus.SessionFailed -> throw AndroidInputSessionFailure(value.message)
                    }
                }
            }
        }
        val cleanup = runCatching {
            runInterruptible(io) {
                check(session.request(AndroidInputRequest.CancelAgent(started.id)) == AndroidInputReply.Accepted) {
                    "副屏取消响应类型错误"
                }
            }
        }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            val cleanupFailure = cleanup.exceptionOrNull()
            if (cleanupFailure != null) {
                val message = "${failure.message}；输入清理失败：${cleanupFailure.message}"
                throw (if (failure is AndroidInputSessionFailure) AndroidInputSessionFailure(message, failure)
                    else IllegalStateException(message, failure))
                    .apply { addSuppressed(cleanupFailure) }
            }
            throw failure
        }
        cleanup.getOrThrow()
    }
}
