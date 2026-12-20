package com.ririv.infinity.androidprivilege

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Binder
import com.ririv.infinity.virtualdisplay.AndroidDisplayBackend
import com.ririv.infinity.virtualdisplay.AndroidControlFailure
import com.ririv.infinity.virtualdisplay.AndroidControlFailure.Reason.CONNECTION_UNAVAILABLE
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo
import com.ririv.infinity.virtualdisplay.AndroidInputSession
import com.ririv.infinity.virtualdisplay.AndroidInputProtocol
import com.ririv.infinity.virtualdisplay.AndroidInputRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import rikka.sui.Sui
import kotlin.coroutines.resume
import java.util.concurrent.atomic.AtomicBoolean

enum class PrivilegeIdentity(val uid: Int) {
    SHELL(2000), ROOT(0);
    companion object {
        fun fromUid(uid: Int) = entries.singleOrNull { it.uid == uid }
            ?: error("不支持的特权服务身份：$uid")
    }
}
enum class PrivilegeSource { SHIZUKU, SUI }

sealed interface PrivilegeStatus {
    data object Unavailable : PrivilegeStatus
    data class Unsupported(val version: Int) : PrivilegeStatus
    data class PermissionRequired(val source: PrivilegeSource, val identity: PrivilegeIdentity) : PrivilegeStatus
    data class Disconnected(val source: PrivilegeSource, val identity: PrivilegeIdentity) : PrivilegeStatus
    data class Connected(val source: PrivilegeSource, val identity: PrivilegeIdentity) : PrivilegeStatus
}

/** 同一套 SDK 适配 Shizuku 与 Sui；授权身份必须与用户确认的身份完全一致。 */
class ShizukuDisplayBackend(private val context: Context) : AndroidDisplayBackend, AutoCloseable {
    private val args = Shizuku.UserServiceArgs(ComponentName(context, DisplayUserService::class.java))
        .tag("infinity-android-display").daemon(false).version(14)
    private sealed interface Link {
        data object Disconnected : Link
        data class Binding(val connection: ServiceConnection) : Link
        data class Ready(val connection: ServiceConnection, val service: IDisplayPrivilegeService,
            val source: PrivilegeSource, val identity: PrivilegeIdentity) : Link
    }
    @Volatile private var link: Link = Link.Disconnected
    private val connectLock = Mutex()
    private val deadListener = Shizuku.OnBinderDeadListener { link = Link.Disconnected }
    init { Shizuku.addBinderDeadListener(deadListener) }

    fun status(): PrivilegeStatus {
        if (!Shizuku.pingBinder()) return PrivilegeStatus.Unavailable
        if (Shizuku.getVersion() < 13) return PrivilegeStatus.Unsupported(Shizuku.getVersion())
        val source = if (Sui.isSui()) PrivilegeSource.SUI else PrivilegeSource.SHIZUKU
        val identity = PrivilegeIdentity.fromUid(Shizuku.getUid())
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            return PrivilegeStatus.PermissionRequired(source, identity)
        }
        val ready = link as? Link.Ready
        return if (ready != null && ready.identity == identity && ready.source == source && ready.service.asBinder().isBinderAlive)
            PrivilegeStatus.Connected(source, identity)
        else PrivilegeStatus.Disconnected(source, identity)
    }

    suspend fun connect(consent: PrivilegeIdentity) = withContext(Dispatchers.Main.immediate) {
        check(connectLock.tryLock()) { "特权服务正在连接" }
        try {
            check(Shizuku.pingBinder()) { "请先安装并启动 Shizuku，或在 root 设备启用 Sui" }
            check(Shizuku.getVersion() >= 13) { "需要 Shizuku/Sui API 13 或更高版本" }
            check(PrivilegeIdentity.fromUid(Shizuku.getUid()) == consent) { "服务权限身份已变化，请刷新并重新确认" }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) requestPermission()
            check(PrivilegeIdentity.fromUid(Shizuku.getUid()) == consent) { "不能把 shell 授权自动升级成 root" }
            disconnect()
            val source = if (Sui.isSui()) PrivilegeSource.SUI else PrivilegeSource.SHIZUKU
            val connected = CompletableDeferred<IDisplayPrivilegeService>()
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    if ((link as? Link.Binding)?.connection === this) connected.complete(IDisplayPrivilegeService.Stub.asInterface(binder))
                }
                override fun onServiceDisconnected(name: ComponentName) {
                    val current = link
                    if ((current is Link.Ready && current.connection === this) ||
                        (current is Link.Binding && current.connection === this)) link = Link.Disconnected
                    connected.completeExceptionally(IllegalStateException("特权服务已断开"))
                }
            }
            link = Link.Binding(connection)
            try {
                Shizuku.bindUserService(args, connection)
                val service = withTimeout(15000) { connected.await() }
                check(service.uid == consent.uid) { "UserService 身份与授权不一致" }
                link = Link.Ready(connection, service, source, consent)
            } catch (error: Exception) {
                disconnect()
                throw error
            }
        } finally { connectLock.unlock() }
    }

    private suspend fun requestPermission() = withTimeout(60000) {
        suspendCancellableCoroutine<Unit> { continuation ->
            val listener = object : Shizuku.OnRequestPermissionResultListener {
                override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                    if (requestCode != PERMISSION_REQUEST) return
                    Shizuku.removeRequestPermissionResultListener(this)
                    if (continuation.isActive) {
                        if (grantResult == PackageManager.PERMISSION_GRANTED) continuation.resume(Unit)
                        else continuation.resumeWith(Result.failure(SecurityException("用户未授权 Shizuku/Sui")))
                    }
                }
            }
            Shizuku.addRequestPermissionResultListener(listener)
            continuation.invokeOnCancellation { Shizuku.removeRequestPermissionResultListener(listener) }
            try { Shizuku.requestPermission(PERMISSION_REQUEST) }
            catch (error: Exception) {
                Shizuku.removeRequestPermissionResultListener(listener)
                if (continuation.isActive) continuation.resumeWith(Result.failure(error))
            }
        }
    }

    fun requireConnected() {
        if (status() !is PrivilegeStatus.Connected)
            throw AndroidControlFailure(CONNECTION_UNAVAILABLE, "请先在设置中连接并授权所选的 Shizuku/Sui 后端")
    }

    private fun service(): IDisplayPrivilegeService {
        requireConnected()
        return (link as? Link.Ready)?.service ?: throw AndroidControlFailure(CONNECTION_UNAVAILABLE, "特权服务已断开")
    }

    fun primaryScreenService(): IDisplayPrivilegeService = service()

    override fun launch(info: AndroidDisplayInfo, component: String) { service().launch(info.displayId, component) }
    override suspend fun createDisplay(surface: android.view.Surface, width: Int, height: Int, density: Int,
        refreshRate: Float,
    ) = RemoteDisplayOutput.create(service(), surface, width, height, density, refreshRate)
    override fun openInput(info: AndroidDisplayInfo): AndroidInputSession {
        return object : AndroidInputSession {
            private val owner = Binder()
            private val remote = service().openInput(info.displayId, info.width, info.height, owner)
            private val closed = AtomicBoolean(false)
            override fun exchange(request: AndroidInputRequest) = run {
                check(!closed.get()) { "实时输入通道已关闭" }
                requireConnected()
                check(owner.isBinderAlive && remote.asBinder().isBinderAlive) { "实时输入服务已断开" }
                AndroidInputProtocol.decodeReply(remote.exchange(AndroidInputProtocol.encode(request)))
            }
            override fun close() { if (closed.compareAndSet(false, true)) remote.close() }
        }
    }

    fun disconnect() {
        val previous = link
        link = Link.Disconnected
        val connection = when (previous) {
            Link.Disconnected -> return
            is Link.Binding -> previous.connection
            is Link.Ready -> previous.connection
        }
        if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, connection, true)
    }
    override fun close() {
        Shizuku.removeBinderDeadListener(deadListener)
        disconnect()
    }
    companion object { private const val PERMISSION_REQUEST = 58217 }
}
