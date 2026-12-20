package com.ririv.infinity.webviewhost

import java.net.URI

/** 只保存页面位置与显示状态，不包含命令、消息或审批。 */
internal sealed interface WebUiDocument {
    val pageUrl: String

    data class Active(override val pageUrl: String) : WebUiDocument
    data class Unavailable(override val pageUrl: String, val reason: RendererExit) : WebUiDocument
}

internal enum class RendererExit { CRASHED, TERMINATED }

internal fun WebUiDocument.navigated(entryUrl: String, pageUrl: String): WebUiDocument {
    // 宿主只恢复自己拥有的文档，不能把外站地址恢复为有平台权限的应用页面。
    if (!pointsToSameDocument(entryUrl, pageUrl)) return this
    return when (this) {
        is WebUiDocument.Active -> copy(pageUrl = pageUrl)
        is WebUiDocument.Unavailable -> this
    }
}

internal fun WebUiDocument.rendererExited(reason: RendererExit): WebUiDocument =
    WebUiDocument.Unavailable(pageUrl, reason)

internal fun WebUiDocument.Unavailable.recover(): WebUiDocument.Active = WebUiDocument.Active(pageUrl)

internal fun WebUiDocument.save(): List<String> = when (this) {
    is WebUiDocument.Active -> listOf("active", pageUrl)
    is WebUiDocument.Unavailable -> listOf("unavailable", pageUrl, reason.name)
}

internal fun restoreWebUiDocument(entryUrl: String, saved: List<String>): WebUiDocument {
    require(pointsToSameDocument(entryUrl, saved[1])) { "Saved page belongs to a different document" }
    return when (saved[0]) {
        "active" -> WebUiDocument.Active(saved[1])
        "unavailable" -> WebUiDocument.Unavailable(saved[1], RendererExit.valueOf(saved[2]))
        else -> error("Unknown saved page state")
    }
}

/** SPA fragment 是页面内部路由，不是新的文档加载请求。 */
internal fun pointsToSameDocument(currentUrl: String?, requestedUrl: String): Boolean {
    if (currentUrl == null) return false
    val current = URI(currentUrl)
    val requested = URI(requestedUrl)
    return current.scheme == requested.scheme &&
        current.rawAuthority == requested.rawAuthority &&
        current.rawPath == requested.rawPath &&
        current.rawQuery == requested.rawQuery
}
