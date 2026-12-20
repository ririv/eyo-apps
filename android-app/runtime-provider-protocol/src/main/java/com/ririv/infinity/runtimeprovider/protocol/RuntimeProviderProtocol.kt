package com.ririv.infinity.runtimeprovider.protocol

import org.json.JSONObject

/** Provider 会话的稳定标识；它不携带 Android 组件或 SSH 凭据。 */
@JvmInline
value class RuntimeProviderSessionId(val value: String) {
    init {
        require(value.isNotBlank()) { "Runtime Provider 会话标识不能为空" }
    }
}

/** Provider 控制面和图形数据面是两个独立通道。 */
sealed interface RuntimeProviderChannel {
    data object Control : RuntimeProviderChannel
    data class Wayland(val sessionId: RuntimeProviderSessionId) : RuntimeProviderChannel
    data class Pty(val sessionId: RuntimeProviderSessionId) : RuntimeProviderChannel
}

sealed interface RuntimeProviderDisplay {
    data object None : RuntimeProviderDisplay
    data class Session(val sessionId: RuntimeProviderSessionId) : RuntimeProviderDisplay
}

sealed interface RuntimeProviderDisplayTarget {
    data class Executable(val program: String) : RuntimeProviderDisplayTarget {
        init {
            require(program.isNotBlank()) { "图形程序名不能为空" }
        }
    }

    data class VirglX11(val program: String) : RuntimeProviderDisplayTarget {
        init {
            require(program.isNotBlank()) { "X11 程序名不能为空" }
        }
    }

    data class ChromiumX11(val sha256: String) : RuntimeProviderDisplayTarget {
        init {
            requireChromiumSha256(sha256)
        }
    }
}

private fun requireChromiumSha256(value: String) {
    require(value.matches(Regex("[0-9a-f]{64}"))) { "Chromium SHA-256 非法" }
}

/** 模型可见的 Provider 请求；认证、socket 和平台环境由宿主负责。 */
sealed interface RuntimeProviderRequest {
    data object Describe : RuntimeProviderRequest

    data class ChromiumInstall(
        val url: String,
        val sha256: String,
    ) : RuntimeProviderRequest {
        init {
            requireChromiumSha256(sha256)
        }
    }

    data class CommandExec(
        val program: String,
        val arguments: List<String> = emptyList(),
        val workingDirectory: String? = null,
        val environment: Map<String, String> = emptyMap(),
        val display: RuntimeProviderDisplay = RuntimeProviderDisplay.None,
    ) : RuntimeProviderRequest {
        init {
            require(program.isNotBlank()) { "程序名不能为空" }
            require(environment.keys.none(String::isBlank)) { "环境变量名不能为空" }
        }
    }

    data class DisplayOpen(
        val ownerId: String,
    ) : RuntimeProviderRequest {
        init {
            require(ownerId.isNotBlank()) { "图形会话归属不能为空" }
        }
    }

    data class DisplayLaunch(
        val sessionId: RuntimeProviderSessionId,
        val target: RuntimeProviderDisplayTarget,
        val arguments: List<String> = emptyList(),
        val workingDirectory: String? = null,
        val environment: Map<String, String> = emptyMap(),
    ) : RuntimeProviderRequest {
        init {
            require(environment.keys.none(String::isBlank)) { "环境变量名不能为空" }
        }
    }

    data class DisplayWindows(
        val sessionId: RuntimeProviderSessionId,
        val includeScreenshot: Boolean = false,
    ) : RuntimeProviderRequest

    data class DisplayFocus(
        val sessionId: RuntimeProviderSessionId,
        val windowId: Long,
    ) : RuntimeProviderRequest

    data class DisplayClose(
        val sessionId: RuntimeProviderSessionId,
    ) : RuntimeProviderRequest

    data class ProcessStop(
        val processId: String,
    ) : RuntimeProviderRequest {
        init {
            require(processId.isNotBlank()) { "进程标识不能为空" }
        }
    }
}

data class RuntimeProviderIncomingRequest(
    val id: Long,
    val request: RuntimeProviderRequest,
)

sealed interface RuntimeProviderCallResult {
    data class Success(val resultJson: String) : RuntimeProviderCallResult
    data class Failure(
        val code: Int,
        val message: String,
        val dataJson: String?,
    ) : RuntimeProviderCallResult
}

data class RuntimeProviderIncomingResponse(
    val id: Long,
    val result: RuntimeProviderCallResult,
)

data class RuntimeProviderDescription(
    val protocolVersion: Int,
    val provider: String,
    val providerVersion: String,
    val architecture: String,
    val capabilities: Set<RuntimeProviderCapability>,
) {
    init {
        require(provider.isNotBlank()) { "Runtime Provider 标识不能为空" }
        require(providerVersion.isNotBlank()) { "Runtime Provider 版本不能为空" }
        require(architecture.isNotBlank()) { "Runtime Provider 架构不能为空" }
    }
}

sealed interface RuntimeProviderCapability {
    data object Describe : RuntimeProviderCapability
    data object ChromiumInstall : RuntimeProviderCapability
    data object CommandExec : RuntimeProviderCapability
    data object DisplayOpen : RuntimeProviderCapability
    data object DisplayLaunch : RuntimeProviderCapability
    data object DisplayClose : RuntimeProviderCapability
    data class Unknown(val wireName: String) : RuntimeProviderCapability
}

/** JSON-RPC 请求编码器；每次调用只产生一行，便于 stdio、SSH 和 Binder 复用。 */
object RuntimeProviderWireCodec {
    fun encodeRequest(id: Long, request: RuntimeProviderRequest): String {
        require(id > 0) { "JSON-RPC 请求标识必须为正数" }
        val method = when (request) {
            RuntimeProviderRequest.Describe -> "provider.describe"
            is RuntimeProviderRequest.ChromiumInstall -> "chromium.install"
            is RuntimeProviderRequest.CommandExec -> "command.exec"
            is RuntimeProviderRequest.DisplayOpen -> "display.open"
            is RuntimeProviderRequest.DisplayLaunch -> "display.launch"
            is RuntimeProviderRequest.DisplayWindows -> "display.windows"
            is RuntimeProviderRequest.DisplayFocus -> "display.focus"
            is RuntimeProviderRequest.DisplayClose -> "display.close"
            is RuntimeProviderRequest.ProcessStop -> "process.stop"
        }
        return jsonObject(
            "jsonrpc" to jsonString("2.0"),
            "id" to id.toString(),
            "method" to jsonString(method),
            "params" to params(request),
        ) + "\n"
    }

    fun decodeRequest(line: String): RuntimeProviderIncomingRequest {
        val message = JSONObject(line)
        require(message.getString("jsonrpc") == "2.0") { "Runtime Provider 请求使用了无效的 JSON-RPC 版本" }
        val id = message.getLong("id")
        require(id > 0) { "JSON-RPC 请求标识必须为正数" }
        val params = message.optJSONObject("params") ?: JSONObject()
        val request = when (val method = message.getString("method")) {
            "provider.describe" -> RuntimeProviderRequest.Describe
            "chromium.install" -> RuntimeProviderRequest.ChromiumInstall(
                url = params.getString("url"),
                sha256 = params.getString("sha256"),
            )
            "command.exec" -> RuntimeProviderRequest.CommandExec(
                program = params.getString("program"),
                arguments = params.optJSONArray("args")?.toStrings().orEmpty(),
                workingDirectory = if (params.isNull("cwd")) null else params.getString("cwd"),
                environment = params.optJSONObject("env")?.toStringMap().orEmpty(),
                display = params.optJSONObject("display")?.toDisplay() ?: RuntimeProviderDisplay.None,
            )
            "display.open" -> RuntimeProviderRequest.DisplayOpen(params.getString("ownerId"))
            "display.launch" -> RuntimeProviderRequest.DisplayLaunch(
                sessionId = params.sessionId(),
                target = params.displayLaunchTarget(),
                arguments = params.optJSONArray("args")?.toStrings().orEmpty(),
                workingDirectory = if (params.isNull("cwd")) null else params.getString("cwd"),
                environment = params.optJSONObject("env")?.toStringMap().orEmpty(),
            )
            "display.windows" -> RuntimeProviderRequest.DisplayWindows(
                sessionId = params.sessionId(),
                includeScreenshot = params.optBoolean("includeScreenshot", false),
            )
            "display.focus" -> RuntimeProviderRequest.DisplayFocus(
                sessionId = params.sessionId(),
                windowId = params.getLong("windowId"),
            )
            "display.close" -> RuntimeProviderRequest.DisplayClose(params.sessionId())
            "process.stop" -> RuntimeProviderRequest.ProcessStop(params.getString("processId"))
            else -> throw IllegalArgumentException("Runtime Provider 不支持控制方法：$method")
        }
        return RuntimeProviderIncomingRequest(id, request)
    }

    fun encodeResponse(id: Long, result: RuntimeProviderCallResult): String {
        require(id > 0) { "JSON-RPC 请求标识必须为正数" }
        val payload = when (result) {
            is RuntimeProviderCallResult.Success -> "\"result\"" to result.resultJson
            is RuntimeProviderCallResult.Failure -> "\"error\"" to jsonObject(
                "code" to result.code.toString(),
                "message" to jsonString(result.message),
                *(result.dataJson?.let { arrayOf("data" to it) } ?: emptyArray()),
            )
        }
        return "{\"jsonrpc\":\"2.0\",\"id\":$id,${payload.first}:${payload.second}}\n"
    }

    fun decodeResponse(line: String): RuntimeProviderIncomingResponse {
        val message = JSONObject(line)
        require(message.getString("jsonrpc") == "2.0") { "Runtime Provider 返回了无效的 JSON-RPC 版本" }
        val id = message.getLong("id")
        require(id > 0) { "JSON-RPC 请求标识必须为正数" }
        val hasResult = message.has("result")
        val hasError = message.has("error")
        require(hasResult.xor(hasError)) { "Runtime Provider 响应必须且只能包含 result 或 error" }
        val result = if (hasResult) {
            RuntimeProviderCallResult.Success(message.get("result").toString())
        } else {
            val error = message.getJSONObject("error")
            RuntimeProviderCallResult.Failure(
                code = error.getInt("code"),
                message = error.getString("message"),
                dataJson = error.opt("data")?.takeUnless { it === JSONObject.NULL }?.toString(),
            )
        }
        return RuntimeProviderIncomingResponse(id, result)
    }

    fun decodeDescription(resultJson: String): RuntimeProviderDescription {
        val value = JSONObject(resultJson)
        return RuntimeProviderDescription(
            protocolVersion = value.getInt("protocolVersion"),
            provider = value.getString("provider"),
            providerVersion = value.getString("providerVersion"),
            architecture = value.getString("architecture"),
            capabilities = value.getJSONArray("capabilities").toStrings()
                .mapTo(linkedSetOf(), ::capability),
        )
    }

    private fun params(request: RuntimeProviderRequest): String = when (request) {
        RuntimeProviderRequest.Describe -> jsonObject()
        is RuntimeProviderRequest.ChromiumInstall -> jsonObject(
            "url" to jsonString(request.url),
            "sha256" to jsonString(request.sha256),
        )
        is RuntimeProviderRequest.CommandExec -> jsonObject(
            "program" to jsonString(request.program),
            "args" to jsonArray(request.arguments),
            "cwd" to (request.workingDirectory?.let(::jsonString) ?: "null"),
            "env" to jsonStringMap(request.environment),
            "display" to display(request.display),
        )
        is RuntimeProviderRequest.DisplayOpen -> jsonObject("ownerId" to jsonString(request.ownerId))
        is RuntimeProviderRequest.DisplayLaunch -> jsonObject(
            "sessionId" to jsonString(request.sessionId.value),
            displayLaunchTarget(request.target),
            "args" to jsonArray(request.arguments),
            "cwd" to (request.workingDirectory?.let(::jsonString) ?: "null"),
            "env" to jsonStringMap(request.environment),
        )
        is RuntimeProviderRequest.DisplayWindows -> jsonObject(
            "sessionId" to jsonString(request.sessionId.value),
            "includeScreenshot" to request.includeScreenshot.toString(),
        )
        is RuntimeProviderRequest.DisplayFocus -> jsonObject(
            "sessionId" to jsonString(request.sessionId.value),
            "windowId" to request.windowId.toString(),
        )
        is RuntimeProviderRequest.DisplayClose -> jsonObject("sessionId" to jsonString(request.sessionId.value))
        is RuntimeProviderRequest.ProcessStop -> jsonObject("processId" to jsonString(request.processId))
    }

    private fun displayLaunchTarget(target: RuntimeProviderDisplayTarget): Pair<String, String> = when (target) {
        is RuntimeProviderDisplayTarget.Executable -> "program" to jsonString(target.program)
        is RuntimeProviderDisplayTarget.VirglX11 -> "target" to jsonObject(
            "kind" to jsonString("virgl-x11"),
            "program" to jsonString(target.program),
        )
        is RuntimeProviderDisplayTarget.ChromiumX11 -> "target" to jsonObject(
            "kind" to jsonString("chromium-x11"),
            "sha256" to jsonString(target.sha256),
        )
    }

    private fun JSONObject.displayLaunchTarget(): RuntimeProviderDisplayTarget {
        require(has("program") xor has("target")) { "图形启动须显式指定 program 或 target" }
        if (has("program")) return RuntimeProviderDisplayTarget.Executable(getString("program"))
        val target = getJSONObject("target")
        return when (val kind = target.getString("kind")) {
            "virgl-x11" -> RuntimeProviderDisplayTarget.VirglX11(target.getString("program"))
            "chromium-x11" -> RuntimeProviderDisplayTarget.ChromiumX11(target.getString("sha256"))
            else -> throw IllegalArgumentException("缺少受支持的图形启动方式：$kind")
        }
    }

    private fun display(display: RuntimeProviderDisplay): String = when (display) {
        RuntimeProviderDisplay.None -> jsonObject("kind" to jsonString("none"))
        is RuntimeProviderDisplay.Session -> jsonObject(
            "kind" to jsonString("session"),
            "sessionId" to jsonString(display.sessionId.value),
        )
    }

    private fun jsonObject(vararg fields: Pair<String, String>): String =
        fields.joinToString(prefix = "{", postfix = "}") { (key, value) ->
            "${jsonString(key)}:$value"
        }

    private fun jsonArray(values: List<String>): String =
        values.joinToString(prefix = "[", postfix = "]", transform = ::jsonString)

    private fun jsonStringMap(values: Map<String, String>): String =
        jsonObject(*values.entries.map { (key, value) -> key to jsonString(value) }.toTypedArray())

    private fun jsonString(value: String): String = buildString(value.length + 2) {
        append('"')
        value.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (character.code < 0x20) {
                    append("\\u%04x".format(character.code))
                } else {
                    append(character)
                }
            }
        }
        append('"')
    }

    private fun JSONObject.sessionId(): RuntimeProviderSessionId =
        RuntimeProviderSessionId(getString("sessionId"))

    private fun JSONObject.toDisplay(): RuntimeProviderDisplay = when (getString("kind")) {
        "none" -> RuntimeProviderDisplay.None
        "session" -> RuntimeProviderDisplay.Session(sessionId())
        else -> throw IllegalArgumentException("不支持的 Runtime Provider display 类型")
    }

    private fun org.json.JSONArray.toStrings(): List<String> =
        List(length()) { index -> getString(index) }

    private fun JSONObject.toStringMap(): Map<String, String> =
        keys().asSequence().associateWith(::getString)

    private fun capability(value: String): RuntimeProviderCapability = when (value) {
        "provider.describe" -> RuntimeProviderCapability.Describe
        "chromium.install" -> RuntimeProviderCapability.ChromiumInstall
        "command.exec" -> RuntimeProviderCapability.CommandExec
        "display.open" -> RuntimeProviderCapability.DisplayOpen
        "display.launch" -> RuntimeProviderCapability.DisplayLaunch
        "display.close" -> RuntimeProviderCapability.DisplayClose
        else -> RuntimeProviderCapability.Unknown(value)
    }
}
