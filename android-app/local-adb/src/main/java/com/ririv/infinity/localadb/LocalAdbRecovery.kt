package com.ririv.infinity.localadb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class AdbCapabilityMode { DISABLED, ENABLED }
interface AdbCapabilityStore { var mode: AdbCapabilityMode }
interface RecoverableAdbConnection {
    fun connectedPort(): Int?
    suspend fun pair(port: Int, code: String)
    suspend fun connect(port: Int)
    fun disconnect()
}

sealed interface AdbRecoveryState {
    data object Disconnected : AdbRecoveryState
    data object Discovering : AdbRecoveryState
    data object WaitingForWireless : AdbRecoveryState
    data class Connecting(val port: Int) : AdbRecoveryState
    data class Connected(val port: Int) : AdbRecoveryState
    data object PairingRequired : AdbRecoveryState
    data class Failed(val message: String) : AdbRecoveryState
}

class AdbAuthorizationRequired : java.io.IOException("本机 ADB 授权已失效，请重新配对")
class AdbDiscoveryUnavailable(val service: LocalAdbService) : java.io.IOException(service.unavailableMessage)

sealed interface AdbCapabilityState {
    data object Disabled : AdbCapabilityState
    data class Enabled(val connection: AdbRecoveryState) : AdbCapabilityState
}

/** 管理本机 ADB 能力与连接恢复；停用关闭执行入口，不重新配对或重放命令。 */
class LocalAdbRecovery(
    private val scope: CoroutineScope,
    private val connection: RecoverableAdbConnection,
    private val discoverPort: suspend () -> Int,
    private val discoverPairingPort: suspend () -> Int,
    private val store: AdbCapabilityStore,
    private val retryDelayMs: Long = 3000,
) {
    private enum class Visibility { FOREGROUND, BACKGROUND }
    private var visibility = Visibility.BACKGROUND
    private var monitor: Job? = null
    private val operations = Mutex()
    private val mutableState = MutableStateFlow<AdbCapabilityState>(when (store.mode) {
        AdbCapabilityMode.DISABLED -> AdbCapabilityState.Disabled
        AdbCapabilityMode.ENABLED -> AdbCapabilityState.Enabled(AdbRecoveryState.Disconnected)
    })
    val state = mutableState.asStateFlow()

    fun onForeground() {
        visibility = Visibility.FOREGROUND
        startMonitor()
    }

    fun onBackground() {
        visibility = Visibility.BACKGROUND
        monitor?.cancel()
        monitor = null
        // 不关闭已有连接，也不取消正在执行的用户命令。
    }

    suspend fun pair(code: String) = userOperation {
        requireEnabled()
        require(code.matches(Regex("[0-9]{6}"))) { "配对码必须为 6 位数字" }
        val port = discoverPairingPort()
        requireEnabled()
        connection.pair(port, code)
        // 配对期间用户也可能停用能力，完成配对不能重新打开执行权限。
        requireEnabled()
        publish(AdbRecoveryState.Discovering)
    }

    fun requireEnabled() {
        check(mutableState.value is AdbCapabilityState.Enabled) { "本机 ADB 已停用，请先在设置中启用" }
    }

    suspend fun setMode(mode: AdbCapabilityMode) {
        if (mode == AdbCapabilityMode.ENABLED) {
            if (mutableState.value is AdbCapabilityState.Enabled) return
            userOperation {
                store.mode = mode
                mutableState.value = AdbCapabilityState.Enabled(AdbRecoveryState.Discovering)
            }
            return
        }
        // 先关闭能力门禁，再等发现／连接结束，迟到回调不能重新启用。
        store.mode = mode
        mutableState.value = AdbCapabilityState.Disabled
        monitor?.cancelAndJoin()
        monitor = null
        connection.disconnect()
        operations.withLock { mutableState.value = AdbCapabilityState.Disabled }
    }

    private suspend fun userOperation(action: suspend () -> Unit) {
        monitor?.cancelAndJoin()
        monitor = null
        try {
            operations.withLock {
                try { action() }
                catch (error: CancellationException) { throw error }
                catch (error: Exception) { publishFailure(error); throw error }
            }
        } finally { startMonitor() }
    }

    private fun startMonitor() {
        val current = mutableState.value as? AdbCapabilityState.Enabled ?: return
        if (visibility != Visibility.FOREGROUND ||
            current.connection == AdbRecoveryState.PairingRequired || monitor?.isActive == true) return
        monitor = scope.launch {
            while (isActive && visibility == Visibility.FOREGROUND && mutableState.value is AdbCapabilityState.Enabled) {
                operations.withLock {
                    val port = connection.connectedPort()
                    if (port != null) publish(AdbRecoveryState.Connected(port))
                    else try { connectOnce() }
                    catch (error: CancellationException) { throw error }
                    catch (error: Exception) { publishFailure(error) }
                }
                if ((mutableState.value as? AdbCapabilityState.Enabled)?.connection == AdbRecoveryState.PairingRequired) return@launch
                delay(retryDelayMs)
            }
        }
    }

    private suspend fun connectOnce() {
        requireEnabled()
        publish(AdbRecoveryState.Discovering)
        val port = discoverPort()
        requireEnabled()
        publish(AdbRecoveryState.Connecting(port))
        connection.connect(port)
        check(connection.connectedPort() == port) { "ADB 连接未就绪" }
        publish(AdbRecoveryState.Connected(port))
    }

    private fun publish(connection: AdbRecoveryState) {
        if (mutableState.value is AdbCapabilityState.Enabled) {
            mutableState.value = AdbCapabilityState.Enabled(connection)
        }
    }

    private fun publishFailure(error: Exception) {
        publish(when (error) {
            is AdbAuthorizationRequired -> AdbRecoveryState.PairingRequired
            is AdbDiscoveryUnavailable -> when (error.service) {
                LocalAdbService.CONNECTION -> AdbRecoveryState.WaitingForWireless
                LocalAdbService.PAIRING -> AdbRecoveryState.PairingRequired
            }
            else -> AdbRecoveryState.Failed(error.message ?: "本机 ADB 连接恢复失败")
        })
    }
}
