package com.ririv.infinity.webui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Serializes runtime permission requests initiated below the Compose UI boundary. */
internal class AppPermissionRequester {
    private val requestMutex = Mutex()

    @Volatile
    private var launcher: ((String) -> Unit)? = null

    @Volatile
    private var pendingResult: CompletableDeferred<Boolean>? = null

    fun attach(launcher: (String) -> Unit) {
        this.launcher = launcher
    }

    fun detach() {
        launcher = null
        pendingResult?.complete(false)
        pendingResult = null
    }

    fun complete(granted: Boolean) {
        pendingResult?.complete(granted)
    }

    suspend fun request(permission: String): Boolean = requestMutex.withLock {
        val activeLauncher = checkNotNull(launcher) {
            "权限请求界面尚未连接"
        }
        val result = CompletableDeferred<Boolean>()
        pendingResult = result
        try {
            withContext(Dispatchers.Main.immediate) {
                activeLauncher(permission)
            }
            result.await()
        } finally {
            if (pendingResult === result) {
                pendingResult = null
            }
        }
    }
}
