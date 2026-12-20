package com.ririv.infinity.webui

import com.ririv.infinity.termux.TermuxCommandPermission
import com.ririv.infinity.termux.TermuxExternalApps
import com.ririv.infinity.termux.TermuxIntegration
import com.ririv.infinity.termux.TermuxIntegrationStatus
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** Termux 集成协议适配，不持有安装或连通状态。 */
class TermuxIntegrationRpc(private val integration: TermuxIntegration) {
    suspend fun handle(method: String, id: Any?): String? {
        if (!method.startsWith(PREFIX)) return null
        return try {
            val result = when (method.removePrefix(PREFIX)) {
                "status" -> integration.status().toTermuxJson()
                "prepareSession" -> integration.prepareSession().toTermuxJson()
                "grant" -> integration.grant().toTermuxJson()
                "verify" -> integration.verify().toTermuxJson()
                "open" -> integration.open().toTermuxJson()
                "install" -> {
                    integration.install()
                    JSONObject()
                }
                else -> return createErrorResponse(id, -32601, "不支持的 Termux 集成操作")
            }
            createResponse(id, result)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            createErrorResponse(id, -32000, error.message ?: "Termux 集成操作失败")
        }
    }

    private companion object {
        const val PREFIX = "i-platform/termux/"
    }
}

internal fun TermuxIntegrationStatus.toTermuxJson(): JSONObject = when (this) {
    TermuxIntegrationStatus.NotInstalled -> JSONObject().put("installed", false)
    is TermuxIntegrationStatus.AwaitingPermission -> JSONObject()
        .put("installed", true)
        .put("permission", JSONObject().put("state", "missing").put("grant", when (grant) {
            TermuxCommandPermission.Missing.FIRST_DIALOG, TermuxCommandPermission.Missing.DIALOG -> "dialog"
            TermuxCommandPermission.Missing.SETTINGS -> "settings"
        }))
        .put("externalApps", JSONObject().put("state", "unverified"))
    is TermuxIntegrationStatus.Authorized -> JSONObject()
        .put("installed", true)
        .put("permission", JSONObject().put("state", "granted"))
        .put("externalApps", JSONObject().put("state", when (externalApps) {
            TermuxExternalApps.UNVERIFIED -> "unverified"
            TermuxExternalApps.ALLOWED -> "allowed"
            TermuxExternalApps.BLOCKED -> "blocked"
        }))
}
