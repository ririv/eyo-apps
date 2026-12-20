package com.ririv.infinity.webviewhost

/**
 * Models whether a message port is attached to a concrete Web document host.
 */
internal sealed interface WebMessageAttachment<out T, out P> {
    data object Detached : WebMessageAttachment<Nothing, Nothing>

    data class Attached<T, P>(
        val target: T,
        val origin: String,
        val port: P,
    ) : WebMessageAttachment<T, P>
}

/** 同一宿主和来源上的 SPA 路由变化不代表文档已经更换。 */
internal fun <T, P> WebMessageAttachment<T, P>.requiresAttachment(
    target: T,
    origin: String,
): Boolean = when (this) {
    WebMessageAttachment.Detached -> true
    is WebMessageAttachment.Attached -> this.target !== target || this.origin != origin
}

/** 仅允许创建发送任务时捕获的连接继续发送，重新附加后旧任务立即失效。 */
internal fun <T, P> WebMessageAttachment<T, P>.portIfCurrent(
    pending: WebMessageAttachment.Attached<T, P>,
): P? = when (this) {
    WebMessageAttachment.Detached -> null
    is WebMessageAttachment.Attached -> port.takeIf { this === pending }
}
