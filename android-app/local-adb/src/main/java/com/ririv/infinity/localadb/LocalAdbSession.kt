package com.ririv.infinity.localadb

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbConnection
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

/** Owns a user-authorized loopback ADB connection, never a remote host or normal app shell. */
class LocalAdbSession(private val context: Context) : Closeable {
    /** Identifies one link. Reconnecting on the same port does not preserve it. */
    class ConnectionId internal constructor()

    sealed interface Status {
        data object Unsupported : Status
        data object Disconnected : Status
        data class Connected(val port: Int, val id: ConnectionId) : Status
    }

    private class Manager(private val identity: AdbIdentity) : AbsAdbConnectionManager() {
        init {
            setApi(Build.VERSION.SDK_INT)
            setHostAddress("127.0.0.1")
            setTimeout(10, TimeUnit.SECONDS)
            setThrowOnUnauthorised(true)
        }
        override fun getPrivateKey() = identity.key
        override fun getCertificate() = identity.certificate
        override fun getDeviceName() = "Eyo"
    }

    private val lock = ReentrantLock()
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private val processes = ConcurrentHashMap.newKeySet<LocalAdbProcess>()
    private sealed interface Link {
        data object Uninitialized : Link
        data class Ready(val manager: Manager) : Link
        data class Connected(val manager: Manager, val connection: AdbConnection, val status: Status.Connected) : Link
        data object Disposed : Link
    }
    private val link = AtomicReference<Link>(Link.Uninitialized)

    fun status(): Status {
        if (Build.VERSION.SDK_INT < 30) return Status.Unsupported
        val current = link.get()
        return if (current is Link.Connected && current.manager.isConnected && link.get() === current) current.status
        else Status.Disconnected
    }

    fun pair(port: Int, code: String) = operation {
        require(port in 1..65535) { "配对端口必须在 1 到 65535 之间" }
        require(code.matches(Regex("[0-9]{6}"))) { "配对码必须为 6 位数字" }
        check(requireManager().pair(port, code)) { "ADB 配对失败" }
    }

    fun connect(port: Int) = operation {
        require(port in 1..65535) { "连接端口必须在 1 到 65535 之间" }
        val adb = requireManager()
        adb.disconnect()
        val previous = link.get()
        check(previous !is Link.Disposed) { "本机 ADB 会话已关闭" }
        val pending = Link.Ready(adb)
        check(link.compareAndSet(previous, pending)) { "ADB 连接已取消" }
        try {
            check(adb.connect(port)) { "ADB 连接失败" }
            val connection = checkNotNull(adb.adbConnection)
            if (!link.compareAndSet(pending, Link.Connected(adb, connection, Status.Connected(port, ConnectionId())))) {
                connection.close()
                error("ADB 连接已取消")
            }
        } catch (error: Exception) {
            adb.disconnect()
            if (error is AdbPairingRequiredException || error is AdbAuthenticationFailedException) {
                throw AdbAuthorizationRequired().apply { initCause(error) }
            }
            throw error
        }
    }

    fun disconnect() {
        // 不等待执行锁，以便关闭正在读取输出的命令。
        val previous = link.getAndUpdate { current ->
            when (current) {
                is Link.Connected -> Link.Ready(current.manager)
                is Link.Ready -> Link.Ready(current.manager)
                else -> current
            }
        }
        if (previous is Link.Connected) previous.connection.close()
        processes.toList().forEach(LocalAdbProcess::close)
    }

    fun openProcess(command: String): LocalAdbProcess = operation {
        require(command.isNotBlank() && command.length <= 65536 && '\u0000' !in command)
        check(status() is Status.Connected) { "本机 ADB 未连接" }
        val current = link.get() as? Link.Connected ?: error("本机 ADB 连接已断开")
        val timeout = timer.schedule({ current.connection.close() }, 10, TimeUnit.SECONDS)
        val stream = try { current.connection.open("exec:$command") } finally { timeout.cancel(false) }
        lateinit var process: LocalAdbProcess
        process = LocalAdbProcess(stream.openInputStream(), stream.openOutputStream(), timer) {
            try { stream.close() } finally { processes.remove(process) }
        }
        processes.add(process)
        if (link.get() !== current) {
            process.close()
            error("ADB 连接已变化")
        }
        process
    }

    private fun requireManager(): Manager {
        check(Build.VERSION.SDK_INT >= 30) { "本机无线 ADB 需要 Android 11 或更高版本" }
        return when (val current = link.get()) {
            Link.Uninitialized -> Manager(AdbIdentity.load(context)).also {
                check(link.compareAndSet(current, Link.Ready(it))) { "本机 ADB 会话已关闭" }
            }
            is Link.Ready -> current.manager
            is Link.Connected -> current.manager
            Link.Disposed -> error("本机 ADB 会话已关闭")
        }
    }

    private fun <T> operation(block: () -> T): T {
        check(lock.tryLock()) { "本机 ADB 正在处理另一个请求" }
        try { return block() } finally { lock.unlock() }
    }

    override fun close() {
        val previous = link.getAndSet(Link.Disposed)
        if (previous is Link.Connected) previous.connection.close()
        processes.toList().forEach(LocalAdbProcess::close)
        timer.shutdownNow()
    }
}
