package com.ririv.infinity.termux

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface TermuxCommandPermission {
    data object Granted : TermuxCommandPermission
    enum class Missing : TermuxCommandPermission { FIRST_DIALOG, DIALOG, SETTINGS }
}

enum class TermuxExternalApps { UNVERIFIED, ALLOWED, BLOCKED }

sealed interface TermuxIntegrationStatus {
    data object NotInstalled : TermuxIntegrationStatus
    data class AwaitingPermission(val grant: TermuxCommandPermission.Missing) : TermuxIntegrationStatus
    data class Authorized(val externalApps: TermuxExternalApps) : TermuxIntegrationStatus
}

/** 发起 Android 授权或打开入口由当前 Activity 宿主提供。 */
interface TermuxIntegrationHost {
    fun commandPermission(): TermuxCommandPermission
    suspend fun requestCommandPermission()
    suspend fun openActivity(intent: Intent): Boolean
}

/** 状态读取不执行命令；只有设置页发起的连通测试才会更新外部命令检测结果。 */
class TermuxIntegration internal constructor(
    private val setup: TermuxSetupAccess,
    private val host: TermuxIntegrationHost,
) {
    constructor(context: Context, host: TermuxIntegrationHost) : this(TermuxSetup(context), host)

    @Volatile
    private var externalApps = TermuxExternalApps.UNVERIFIED
    private val grantMutex = Mutex()

    fun status(): TermuxIntegrationStatus {
        if (!setup.isInstalled()) {
            externalApps = TermuxExternalApps.UNVERIFIED
            return TermuxIntegrationStatus.NotInstalled
        }
        return when (val permission = host.commandPermission()) {
            TermuxCommandPermission.Granted -> TermuxIntegrationStatus.Authorized(externalApps)
            is TermuxCommandPermission.Missing -> {
                externalApps = TermuxExternalApps.UNVERIFIED
                TermuxIntegrationStatus.AwaitingPermission(permission)
            }
        }
    }

    // 新会话只允许首次弹窗。拒绝后，重复申请或跳转系统设置都必须由用户主动触发。
    suspend fun prepareSession(): TermuxIntegrationStatus = grantMutex.withLock {
        val current = status()
        if (current !is TermuxIntegrationStatus.AwaitingPermission ||
            current.grant != TermuxCommandPermission.Missing.FIRST_DIALOG
        ) return@withLock current
        host.requestCommandPermission()
        status()
    }

    suspend fun grant(): TermuxIntegrationStatus = grantMutex.withLock {
        requireInstalled()
        host.requestCommandPermission()
        status()
    }

    suspend fun verify(): TermuxIntegrationStatus {
        requireInstalled()
        check(host.commandPermission() == TermuxCommandPermission.Granted) { "需要先授予 Termux 执行命令权限" }
        externalApps = if (setup.verify()) TermuxExternalApps.ALLOWED else TermuxExternalApps.BLOCKED
        return status()
    }

    suspend fun open(): TermuxIntegrationStatus {
        val intent = checkNotNull(setup.launchIntent()) { "Termux 未安装" }
        // 用户打开 Termux 后可改变其配置，之前的检测结果不再成立。
        externalApps = TermuxExternalApps.UNVERIFIED
        check(host.openActivity(intent)) { "无法打开 Termux" }
        return status()
    }

    suspend fun install() {
        check(host.openActivity(Intent(Intent.ACTION_VIEW, Uri.parse(INSTALL_URL)))) { "无法打开 Termux 安装页面" }
    }

    private fun requireInstalled() = check(setup.isInstalled()) { "Termux 未安装" }

    private companion object {
        const val INSTALL_URL = "https://f-droid.org/packages/com.termux/"
    }
}
