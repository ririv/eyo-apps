package com.ririv.infinity

import com.ririv.infinity.virtualdisplay.AndroidControlFailure
import com.ririv.infinity.virtualdisplay.AndroidControlFailure.Reason

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.os.Build
import com.ririv.infinity.localadb.AdbCapabilityMode
import com.ririv.infinity.localadb.AdbCapabilityState
import com.ririv.infinity.localadb.AdbRecoveryState
import com.ririv.infinity.localadb.AdbCapabilityStore
import com.ririv.infinity.localadb.LocalAdbDiscovery
import com.ririv.infinity.localadb.LocalAdbService
import com.ririv.infinity.localadb.LocalAdbRecovery
import com.ririv.infinity.localadb.RecoverableAdbConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import com.ririv.infinity.localadb.LocalAdbSession
import com.ririv.infinity.virtualdisplay.AndroidDisplayBackend
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo
import com.ririv.infinity.virtualdisplay.AndroidInputSession
import com.ririv.infinity.virtualdisplay.AndroidInputRequest
import com.ririv.infinity.virtualdisplay.AndroidInputReply
import java.util.concurrent.atomic.AtomicReference
import com.ririv.infinity.androidprivilege.ShizukuDisplayBackend
import com.ririv.infinity.androidprivilege.PrivilegeIdentity
import com.ririv.infinity.androidprivilege.PrivilegeStatus
import com.ririv.infinity.phonecontrol.AndroidShellExecutor
import com.ririv.infinity.accessibility.PhoneAccessibilityService
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** 无障碍独立启用；Android Shell 与原生副屏共用一个显式选定的特权来源。 */
class LocalAdbViewModel(application: Application) : AndroidViewModel(application), AndroidDisplayBackend {
    private val adbDisplayService = AtomicReference<com.ririv.infinity.androidprivilege.IDisplayPrivilegeService?>(null)
    private val session = LocalAdbSession(application)
    private val inputSession = AtomicReference<AndroidInputSession?>(null)
    private val primaryConnection = AtomicReference<AdbPrivilegeConnection?>(null)
    private val primaryLock = Mutex()
    private val selectionLock = Mutex()
    val supportsLocalAdb get() = Build.VERSION.SDK_INT >= 30
    val shizuku = ShizukuDisplayBackend(application)
    enum class PrivilegedSource { DISABLED, ADB, SHIZUKU }
    private val preferences = application.getSharedPreferences("phone-control", 0)
    @Volatile var privilegedSource = PrivilegedSource.DISABLED
        private set
    @Volatile var accessibilityEnabled = false
        private set
    /** 用户是否允许 Agent 操控手机，默认允许；关闭时拒绝所有操控，但保留通道配置。 */
    @Volatile var authorized: Boolean = preferences.getBoolean("authorized", true)
        private set
    private val primaryRevision = AtomicLong()
    private val privilegedRevision = AtomicLong()
    val supportsAccessibility get() = PhoneAccessibilityService.supported(getApplication())
    val primaryAccessRevision get() = primaryRevision.get()

    init {
        val saved = preferences.getString("source", PrivilegedSource.DISABLED.name)!!
        if (saved == "ACCESSIBILITY") {
            // 保留用户原来选中的无障碍，不因升级激活任何特权来源。
            accessibilityEnabled = true
            preferences.edit().putBoolean("accessibility_enabled", true)
                .putString("source", PrivilegedSource.DISABLED.name).apply()
        } else {
            privilegedSource = PrivilegedSource.valueOf(saved)
            accessibilityEnabled = preferences.getBoolean("accessibility_enabled", false)
        }
    }

    suspend fun authorize(value: Boolean) {
        if (authorized == value) return
        authorized = value
        primaryRevision.incrementAndGet()
        privilegedRevision.incrementAndGet()
        preferences.edit().putBoolean("authorized", value).apply()
        if (!value) {
            inputSession.getAndSet(null)?.close()
            releasePrimaryScreen()
        }
    }

    private fun requireAuthorized() {
        if (!authorized) throw AndroidControlFailure(
            Reason.AUTHORIZATION_REQUIRED, "手机操控未授权，请先在系统权限中打开「手机操控」",
        )
    }

    private fun storeSource(value: PrivilegedSource) {
        if (privilegedSource == value) return
        privilegedSource = value
        privilegedRevision.incrementAndGet()
        if (!accessibilityEnabled) primaryRevision.incrementAndGet()
        preferences.edit().putString("source", value.name).apply()
    }

    fun setAccessibilityEnabled(enabled: Boolean) {
        require(!enabled || supportsAccessibility) { "当前版本不支持无障碍主屏控制" }
        if (accessibilityEnabled == enabled) return
        // 仅使主屏观察失效，不关闭副屏、ADB 或已经借出的 Android Shell。
        accessibilityEnabled = enabled
        primaryRevision.incrementAndGet()
        preferences.edit().putBoolean("accessibility_enabled", enabled).apply()
    }
    private val discovery = LocalAdbDiscovery(application)
    val recovery = LocalAdbRecovery(
        viewModelScope,
        object : RecoverableAdbConnection {
            override fun connectedPort() = (session.status() as? LocalAdbSession.Status.Connected)?.port
            override suspend fun pair(port: Int, code: String) = runInterruptible(Dispatchers.IO) { session.pair(port, code) }
            override suspend fun connect(port: Int) = runInterruptible(Dispatchers.IO) { session.connect(port) }
            override fun disconnect() = session.disconnect()
        },
        { discovery.awaitPort(LocalAdbService.CONNECTION) },
        { discovery.awaitPort(LocalAdbService.PAIRING) },
        // ADB 连接管理只读取特权来源，不保存另一份来源选择。
        object : AdbCapabilityStore {
            override var mode: AdbCapabilityMode
                get() = if (privilegedSource == PrivilegedSource.ADB) AdbCapabilityMode.ENABLED else AdbCapabilityMode.DISABLED
                set(value) {
                    check(value == mode) { "ADB 连接状态必须由已选特权来源驱动" }
                }
        },
    )

    fun onForeground() { if (Build.VERSION.SDK_INT >= 30) recovery.onForeground() }
    fun onBackground() { recovery.onBackground() }
    val androidShellAvailable: Boolean
        get() = authorized && when (privilegedSource) {
            PrivilegedSource.ADB -> session.status() is LocalAdbSession.Status.Connected
            PrivilegedSource.SHIZUKU -> shizuku.status() is PrivilegeStatus.Connected
            PrivilegedSource.DISABLED -> false
        }
    /** Separates the system shell identity from the normal app/Termux workspace. */
    suspend fun androidShellExecutor(): AndroidShellExecutor {
        primaryLock.lock()
        try {
            val selected = privilegedSource
            val revision = privilegedRevision.get()
            requireDisplayBackend()
            val (service, requireOwnership) = when (selected) {
                PrivilegedSource.ADB -> {
                    val connection = requireAdbPrivilegeConnection()
                    connection.service to { requireCurrentAdbPrivilegeConnection(connection) }
                }
                PrivilegedSource.SHIZUKU -> {
                    val selectedService = shizuku.primaryScreenService()
                    selectedService to {
                        if (shizuku.primaryScreenService().asBinder() != selectedService.asBinder())
                            throw AndroidControlFailure(Reason.AUTHORIZATION_REQUIRED, "特权服务连接已变化，请重新选择执行器")
                    }
                }
                PrivilegedSource.DISABLED -> throw AndroidControlFailure(
                    Reason.UNSUPPORTED, "所选手机操控方式不提供 Android Shell",
                )
            }
            val identity = PrivilegeIdentity.fromUid(service.uid)
            if (selected == PrivilegedSource.ADB) check(identity == PrivilegeIdentity.SHELL) { "本机 ADB 连接未使用 shell 身份" }
            fun requireCurrent() {
                if (privilegedSource != selected || privilegedRevision.get() != revision || !service.asBinder().isBinderAlive)
                    throw AndroidControlFailure(Reason.AUTHORIZATION_REQUIRED, "Android Shell 权限来源已变化，请重新选择执行器")
                requireDisplayBackend()
                requireOwnership()
            }
            requireCurrent()
            return AndroidShellExecutor(service, ::requireCurrent)
        } finally { primaryLock.unlock() }
    }

    suspend fun selectPrivilegedSource(value: PrivilegedSource) = selectionLock.withLock {
        val previous = privilegedSource
        if (previous == value) return@withLock
        require(value != PrivilegedSource.ADB || supportsLocalAdb) { "本机无线 ADB 需要 Android 11 或更高版本" }
        // 用户已确认的来源变更不能因调用方取消而只落盘、不更新连接管理。
        withContext(NonCancellable) {
            storeSource(value)
            try {
                inputSession.getAndSet(null)?.close()
                releasePrimaryScreen()
                if (previous == PrivilegedSource.SHIZUKU) shizuku.disconnect()
            } finally {
                recovery.setMode(if (value == PrivilegedSource.ADB) AdbCapabilityMode.ENABLED else AdbCapabilityMode.DISABLED)
            }
        }
    }

    fun requireDisplayBackend() {
        requireAuthorized()
        when (privilegedSource) {
            PrivilegedSource.DISABLED -> throw AndroidControlFailure(
                Reason.AUTHORIZATION_REQUIRED, "Android 副屏和 Shell 需要启用本机 ADB 或 Shizuku／Sui",
            )
            PrivilegedSource.ADB -> requireAdbConnected()
            PrivilegedSource.SHIZUKU -> shizuku.requireConnected()
        }
    }

    // 恢复循环暂停时，已断开的会话不能继续报告为已连接。
    internal fun adbStatus(): AdbCapabilityState {
        val state = recovery.state.value
        if (state is AdbCapabilityState.Enabled && state.connection is AdbRecoveryState.Connected &&
            session.status() !is LocalAdbSession.Status.Connected)
            return AdbCapabilityState.Enabled(AdbRecoveryState.Disconnected)
        return state
    }

    private fun requireAdbConnected() {
        recovery.requireEnabled()
        if (session.status() !is LocalAdbSession.Status.Connected)
            throw AndroidControlFailure(Reason.CONNECTION_UNAVAILABLE, "本机 ADB 尚未连接，请检查系统无线调试")
    }

    fun requirePrimaryBackend() {
        requireAuthorized()
        if (accessibilityEnabled) requireAccessibilityBackend()
        else if (privilegedSource == PrivilegedSource.DISABLED) throw AndroidControlFailure(
            Reason.AUTHORIZATION_REQUIRED, "主屏操控需要启用无障碍、本机 ADB 或 Shizuku／Sui",
        ) else requireDisplayBackend()
    }

    fun requireAccessibilityBackend(): PhoneAccessibilityService {
        requireAuthorized()
        if (!accessibilityEnabled) throw AndroidControlFailure(
            Reason.UNSUPPORTED, "读取控件树需要在设置中启用无障碍",
        )
        return PhoneAccessibilityService.current(getApplication()).takeIf { supportsAccessibility }
            ?: throw AndroidControlFailure(Reason.CONNECTION_UNAVAILABLE, "无障碍服务未连接，请在系统设置中开启")
    }

    suspend fun readDisplayUiTree(display: AndroidDisplayInfo): JSONObject {
        val accessibilityRevision = primaryAccessRevision
        val sourceRevision = privilegedRevision.get()
        val service = requireAccessibilityBackend()
        val captured = service.readDisplayUiTree(display.displayId) {
            requireDisplayBackend()
            check(primaryAccessRevision == accessibilityRevision && privilegedRevision.get() == sourceRevision &&
                requireAccessibilityBackend() === service) {
                "手机操控授权或连接来源已变化，请重新读取副屏控件树"
            }
        }
        return JSONObject().put("packageName", captured.targetPackage)
            .put("nodes", captured.tree.nodes).put("truncated", captured.tree.truncated)
    }

    suspend fun primaryScreen(): PrimaryScreenConnection {
        primaryLock.lock()
        try {
            val revision = primaryAccessRevision
            val useAccessibility = accessibilityEnabled
            val source = privilegedSource
            fun requireCurrent() {
                if (primaryAccessRevision != revision || accessibilityEnabled != useAccessibility ||
                    (!useAccessibility && privilegedSource != source))
                    throw AndroidControlFailure(Reason.SCREENSHOT_REQUIRED, "手机控制授权或来源已变化，请重新截图")
                if (useAccessibility) requireAccessibilityBackend() else requirePrimaryBackend()
            }
            requireCurrent()
            val connection = if (useAccessibility) {
                PrimaryScreenConnection.Accessibility(requireAccessibilityBackend(), ::requireCurrent)
            } else when (source) {
                PrivilegedSource.DISABLED -> error("手机主屏操控通道未开启")
                PrivilegedSource.SHIZUKU -> PrimaryScreenConnection.Privileged(shizuku.primaryScreenService(), ::requireCurrent)
                PrivilegedSource.ADB -> {
                    val adb = requireAdbPrivilegeConnection()
                    PrimaryScreenConnection.Privileged(adb.service) {
                        requireCurrent()
                        requireCurrentAdbPrivilegeConnection(adb)
                    }
                }
            }
            requireCurrent()
            return connection
        } finally { primaryLock.unlock() }
    }

    private fun adbConnectionId() = (session.status() as? LocalAdbSession.Status.Connected)?.id

    private fun staleAdbPrivilegeConnection() = AndroidControlFailure(
        Reason.CONNECTION_UNAVAILABLE, "本机 ADB 特权服务已断开，请重新发起操作",
    )

    private fun requireCurrentAdbPrivilegeConnection(connection: AdbPrivilegeConnection) {
        if (primaryConnection.get() !== connection || !connection.isCurrent(adbConnectionId()))
            throw staleAdbPrivilegeConnection()
    }

    private suspend fun requireAdbPrivilegeConnection(): AdbPrivilegeConnection = withContext(Dispatchers.IO) {
        val link = adbConnectionId() ?: throw staleAdbPrivilegeConnection()
        val cached = primaryConnection.get()
        if (cached?.isCurrent(link) == true) return@withContext cached

        // 新操作可以创建新服务，已经借出的命令和主屏输入仍绑定旧连接，不会转派或重试。
        if (cached != null && primaryConnection.compareAndSet(cached, null)) cached.close()
        val opened = AdbPrivilegeConnection.open(getApplication(), session, link)
        try {
            requireAuthorized()
            if (privilegedSource != PrivilegedSource.ADB || !opened.isCurrent(adbConnectionId()))
                throw staleAdbPrivilegeConnection()
            primaryConnection.set(opened)
        } catch (error: Exception) {
            try { opened.close() } catch (closeError: Exception) { error.addSuppressed(closeError) }
            throw error
        }
        opened
    }

    suspend fun releasePrimaryScreen() = kotlinx.coroutines.withContext(Dispatchers.IO) {
        primaryLock.lock()
        try { primaryConnection.getAndSet(null)?.close() } finally { primaryLock.unlock() }
    }

    override fun launch(info: AndroidDisplayInfo, component: String) {
        requireAuthorized()
        when (privilegedSource) {
            PrivilegedSource.DISABLED -> requireDisplayBackend()
            PrivilegedSource.ADB -> {
                requireDisplayBackend()
                checkNotNull(adbDisplayService.get()) { "Android 副屏显示服务尚未就绪" }.launch(info.displayId, component)
            }
            PrivilegedSource.SHIZUKU -> shizuku.launch(info, component)
        }
    }

    override suspend fun createDisplay(surface: android.view.Surface, width: Int, height: Int, density: Int, refreshRate: Float)
        : com.ririv.infinity.virtualdisplay.AndroidDisplayOutput {
        requireDisplayBackend()
        val selected = privilegedSource
        return when (selected) {
            PrivilegedSource.DISABLED -> error("手机特权通道未开启")
            PrivilegedSource.ADB -> AdbDisplayOutput.create(getApplication(), session, surface, width, height, density, refreshRate,
                { adbDisplayService.set(it) }, { adbDisplayService.compareAndSet(it, null) })
            PrivilegedSource.SHIZUKU -> shizuku.createDisplay(surface, width, height, density, refreshRate)
        }.also { if (privilegedSource != selected) { it.close(); error("副屏控制后端已切换") } }
    }

    override fun openInput(info: AndroidDisplayInfo): AndroidInputSession {
        requireDisplayBackend()
        val selected = privilegedSource
        val opened = when (selected) {
            PrivilegedSource.DISABLED -> error("手机特权通道未开启")
            PrivilegedSource.ADB -> AdbDisplayInputSession.open(getApplication(), session, info)
            PrivilegedSource.SHIZUKU -> shizuku.openInput(info)
        }
        if (privilegedSource != selected) { opened.close(); error("副屏控制后端已切换") }
        val guarded = object : AndroidInputSession {
            override fun exchange(request: AndroidInputRequest): AndroidInputReply {
                check(privilegedSource == selected) { "副屏控制后端已切换" }
                requireDisplayBackend()
                return opened.exchange(request)
            }
            override fun close() { opened.close(); inputSession.compareAndSet(this, null) }
        }
        inputSession.getAndSet(guarded)?.close()
        return guarded
    }

    override fun onCleared() {
        primaryConnection.getAndSet(null)?.let { connection ->
            Thread({
                try { connection.close() }
                catch (error: Exception) { android.util.Log.e("PrimaryScreen", "主屏服务释放失败", error) }
            }, "primary-screen-close").start()
        }
        inputSession.getAndSet(null)?.close()
        recovery.onBackground()
        session.close()
        shizuku.close()
        super.onCleared()
    }
}
