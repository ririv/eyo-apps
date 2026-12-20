package com.ririv.infinity.webui

import java.net.URI
import java.net.URISyntaxException

/** 外部链接只允许请求打开已有会话，不能携带执行动作或访问参数。 */
internal fun conversationLinkHash(link: String?, scheme: String): String? {
    if (link == null) return null
    val uri = try { URI(link) } catch (_: URISyntaxException) { return null }
    if (uri.scheme != scheme || uri.rawAuthority != "threads" ||
        uri.rawQuery != null || uri.rawFragment != null) return null
    val path = uri.rawPath ?: return null
    val segment = path.removePrefix("/")
    if (!path.startsWith("/") || segment.isEmpty() || '/' in segment || '\uFFFD' in uri.path) return null
    return "#/chat/$segment"
}
