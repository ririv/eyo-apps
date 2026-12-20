package com.ririv.infinity.webui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 一个启动尝试由所有调用方共享；失败只允许由用户显式重试。 */
internal class EngineStartup<T : Any>(
    private val scope: CoroutineScope,
    private val initialize: suspend () -> T,
) {
    sealed interface State<out T : Any> {
        data object Idle : State<Nothing>
        data class Starting<T : Any>(val result: Deferred<Outcome<T>>) : State<T>
    }

    sealed interface Outcome<out T : Any> : State<T> {
        data class Ready<T : Any>(val engine: T) : Outcome<T>
        data class Failed(val cause: Exception) : Outcome<Nothing>
    }

    private val lock = Any()
    private val mutableState = MutableStateFlow<State<T>>(State.Idle)
    val state = mutableState.asStateFlow()
    val readyEngine: T?
        get() = (state.value as? Outcome.Ready)?.engine

    fun start() = synchronized(lock) {
        if (state.value == State.Idle) begin()
    }

    fun retry(): Boolean = synchronized(lock) {
        if (state.value !is Outcome.Failed) return@synchronized false
        begin()
        true
    }

    suspend fun await(): T {
        val current = synchronized(lock) {
            start()
            state.value
        }
        val outcome = when (current) {
            is State.Starting -> current.result.await()
            is Outcome -> current
            State.Idle -> error("Startup attempt was not created")
        }
        return when (outcome) {
            is Outcome.Ready -> outcome.engine
            is Outcome.Failed -> throw AgentHostUnavailable(outcome.cause)
        }
    }

    private fun begin() {
        val result = CompletableDeferred<Outcome<T>>(scope.coroutineContext[Job])
        mutableState.value = State.Starting(result)
        scope.launch {
            val outcome = try {
                Outcome.Ready(initialize())
            } catch (error: CancellationException) {
                // 父作用域关闭时一起取消；尝试内部超时则仍要结束本次启动。
                currentCoroutineContext().ensureActive()
                Outcome.Failed(error)
            } catch (error: Exception) {
                Outcome.Failed(error)
            }
            synchronized(lock) {
                mutableState.value = outcome
                result.complete(outcome)
            }
        }
    }
}
