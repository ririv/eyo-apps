package com.ririv.infinity.webui

import android.content.Context
import com.ririv.infinity.R
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

/** 待办动作和可发送的结果绑定；界面只能提交当前卡片提供的操作。 */
internal class FloatingPendingInteraction(
    val key: String,
    val projection: JSONObject,
    val actions: Map<String, (JSONObject) -> JSONObject>,
    val authorizationUrls: Map<String, String> = emptyMap(),
)

internal class FloatingInteractionProjection(private val context: Context) {
    private class Action(val id: String, val json: JSONObject, val decide: (JSONObject) -> JSONObject)

    fun build(request: NativeAppServerClient.Request, fileDetails: List<String> = emptyList()): FloatingPendingInteraction {
        val params = request.params
        val command = params.string("command")
        val displayCommand = params.string("infinityDisplayCommand")
        val network = params.optJSONObject("networkApprovalContext")?.string("host")
        val reason = params.string("reason")
        val isCommand = request.kind == ServerInteractionKind.COMMAND_APPROVAL
        val cwd = params.string("cwd")
        val summary = reason?.takeUnless { isCommand && it.trim() == command?.trim() }
        val details = if (isCommand) listOfNotNull(summary, network).toMutableList()
            else listOfNotNull(command, network, cwd, reason).toMutableList()
        val label = context.getString(R.string.floating_assistant_approval)
        var title = label
        var body = form()
        var permissionGroups = JSONArray()
        val actions = mutableListOf<Action>()
        val utilities = mutableListOf<JSONObject>()
        val authorizationUrls = mutableMapOf<String, String>()
        fun decision(value: String, text: Int) {
            val icon = when (value) {
                "decline" -> "close"
                "cancel" -> "stop"
                else -> "check"
            }
            actions += action(value, text, value !in setOf("decline", "cancel"), icon) {
                JSONObject().put("decision", value)
            }
        }
        when (request.kind) {
            ServerInteractionKind.COMMAND_APPROVAL -> {
                val permissions = FloatingPermissionDetails.read(context, params.optJSONObject("additionalPermissions"))
                permissionGroups = permissions.groups
                val reviewable = permissions.complete && (command != null || network != null)
                val decisions = params.optJSONArray("availableDecisions")?.values()
                    ?: listOf("accept", "decline", "cancel")
                for (option in decisions) when (option) {
                    "decline" -> decision("decline", R.string.floating_assistant_deny)
                    "cancel" -> decision("cancel", R.string.floating_assistant_stop)
                    "accept" -> if (reviewable) decision("accept", R.string.floating_assistant_allow)
                    "acceptForSession" -> if (reviewable) actions += action(
                        "acceptForSession", R.string.floating_approval_allow_session, true, "check-check",
                    ) { JSONObject().put("decision", option) }
                    is JSONObject -> if (reviewable) addPolicyAction(option, actions)
                }
                if (!reviewable) details += context.getString(R.string.floating_approval_incomplete)
            }
            ServerInteractionKind.PERMISSION_APPROVAL -> {
                title = context.getString(R.string.floating_permissions_title)
                val permissions = params.getJSONObject("permissions")
                val review = FloatingPermissionDetails.read(context, permissions)
                permissionGroups = review.groups
                actions += action("decline", R.string.floating_assistant_deny, false) {
                    JSONObject().put("permissions", JSONObject()).put("scope", "turn")
                }
                if (review.complete && review.groups.length() > 0) {
                    fun grant(id: String, label: Int, scope: String, icon: String, strict: Boolean = false) {
                        actions += action(id, label, true, icon) {
                            JSONObject().put("permissions", permissions).put("scope", scope).apply {
                                if (strict) put("strictAutoReview", true)
                            }
                        }
                    }
                    grant("turn", R.string.floating_approval_allow_turn, "turn", "check")
                    grant("strictTurn", R.string.floating_approval_allow_strict, "turn", "shield-check", strict = true)
                    grant("session", R.string.floating_approval_allow_session, "session", "check-check")
                } else {
                    details += context.getString(R.string.floating_approval_incomplete)
                }
            }
            ServerInteractionKind.FILE_APPROVAL -> {
                title = context.getString(R.string.floating_file_approval_title)
                decision("decline", R.string.floating_assistant_deny)
                decision("cancel", R.string.floating_assistant_stop)
                if (fileDetails.isNotEmpty()) {
                    details += fileDetails
                    decision("accept", R.string.floating_assistant_allow)
                    decision("acceptForSession", R.string.floating_approval_allow_session)
                } else {
                    details += context.getString(R.string.floating_file_approval_details_missing)
                }
            }
            ServerInteractionKind.USER_INPUT -> {
                title = context.getString(R.string.floating_assistant_ask)
                val questions = params.getJSONArray("questions").objects()
                if (questions.isNotEmpty()) {
                    body = JSONObject().put("type", "questionnaire").put("pages", JSONArray(questions.map { question ->
                        val id = question.getString("id")
                        val prompt = question.getString("question")
                        val options = question.optJSONArray("options")?.objects().orEmpty()
                        val other = question.optBoolean("isOther")
                        val fields = when {
                            options.isEmpty() -> listOf(text(id, prompt, question.optBoolean("isSecret"), true))
                            else -> listOf(choice(id, prompt, options, !other)) +
                                if (other) listOf(text("$id:other", context.getString(R.string.floating_assistant_other),
                                    question.optBoolean("isSecret"), false)) else emptyList()
                        }
                        JSONObject().put("fields", JSONArray(fields))
                    }))
                    actions += action("cancel", R.string.floating_assistant_cancel, false) { JSONObject().put("answers", JSONObject()) }
                    actions += action("reply", R.string.floating_assistant_reply, true) { values ->
                        val replies = JSONObject()
                        for (question in questions) {
                            val id = question.getString("id")
                            val options = question.optJSONArray("options")?.objects().orEmpty()
                            val option = values.string(id)
                            val other = values.string("$id:other").takeIf { question.optBoolean("isOther") }
                            val answer = if (options.isEmpty()) option else other
                                ?: option?.takeIf { picked -> options.any { it.getString("label") == picked } }
                            require(!answer.isNullOrBlank()) { "问题缺少有效回答" }
                            replies.put(id, JSONObject().put("answers", JSONArray().put(answer)))
                        }
                        JSONObject().put("answers", replies)
                    }
                }
            }
            ServerInteractionKind.MCP_FORM, ServerInteractionKind.MCP_URL -> {
                title = context.getString(R.string.floating_mcp_title)
                params.string("serverName")?.let(details::add)
                params.string("message")?.let(details::add)
                fun reply(content: JSONObject) = JSONObject().put("action", "accept").put("content", content)
                    .put("_meta", params.opt("_meta") ?: JSONObject.NULL)
                actions += action("decline", R.string.floating_assistant_deny, false) {
                    JSONObject().put("action", "decline").put("content", JSONObject.NULL).put("_meta", JSONObject.NULL)
                }
                if (request.kind == ServerInteractionKind.MCP_URL) {
                    val url = params.getString("url")
                    val uri = runCatching { URI(url) }.getOrNull()
                    if (uri != null && uri.scheme?.lowercase() in setOf("http", "https") &&
                        uri.host != null && uri.rawUserInfo == null
                    ) {
                        details += url
                        utilities += JSONObject().put("id", "openUrl").put("type", "utility").put("icon", "external-link")
                            .put("label", context.getString(R.string.floating_mcp_open_authorization))
                        authorizationUrls["openUrl"] = url
                        actions += action("accept", R.string.floating_assistant_allow, true) { reply(JSONObject()) }
                    } else {
                        details += context.getString(R.string.floating_mcp_invalid_url)
                    }
                } else {
                    val fields = params.getJSONObject("requestedSchema").let(::mcpFields)
                    if (fields == null) details += context.getString(R.string.floating_mcp_unsupported_fields)
                    else {
                        body = form(fields.map { it.projection })
                        actions += action("reply", R.string.floating_assistant_reply, true) { values ->
                            reply(JSONObject().also { content ->
                                fields.forEach { field -> field.read(values)?.let { content.put(field.id, it) } }
                            })
                        }
                    }
                }
            }
        }
        if (actions.isEmpty()) details += context.getString(R.string.floating_assistant_inline_unavailable)
        val encoded = JSONObject().put("type", "waiting").put("key", request.key)
            .put("label", label).put("title", title).put("details", JSONArray(details))
            .put("body", body).put("actions", JSONArray(utilities + actions.map(Action::json))).put("permissions", permissionGroups)
        if (isCommand && command != null) {
            encoded.put("command", JSONObject()
                .put("text", displayCommand ?: command)
                .put("launchText", command.takeIf { displayCommand != null })
                .put("cwd", cwd))
        }
        return FloatingPendingInteraction(request.key, encoded, actions.associate { it.id to it.decide }, authorizationUrls)
    }

    private fun addPolicyAction(option: JSONObject, actions: MutableList<Action>) {
        option.optJSONObject("acceptWithExecpolicyAmendment")?.let { value ->
            val prefix = value.getJSONArray("execpolicy_amendment").values().joinToString(" ")
            actions += action("commandRule", R.string.floating_approval_command_rule, true, "shield-check",
                labelArgs = listOf(prefix)) { JSONObject().put("decision", option) }
            return
        }
        val rule = option.optJSONObject("applyNetworkPolicyAmendment")?.getJSONObject("network_policy_amendment") ?: return
        val host = rule.getString("host")
        val operation = rule.getString("action")
        when (operation) {
            "allow" -> actions += action("network:allow:$host", R.string.floating_approval_allow_host, true, "globe",
                labelArgs = listOf(host)) { JSONObject().put("decision", option) }
            "deny" -> actions += action("network:deny:$host", R.string.floating_approval_deny_host, false, "ban",
                labelArgs = listOf(host)) { JSONObject().put("decision", option) }
        }
    }

    fun buildHost(request: NativeAppServerClient.HostRequest): FloatingPendingInteraction {
        return when (request.kind) {
            "phoneControlApproval" -> buildPhoneControl(request.key, request.payload.getJSONObject("request"))
            "executionApproval" -> buildSshApproval(
                request.key, FloatingSshRequest.parse(request.payload.getJSONObject("request")),
            )
            else -> unsupportedCard(request.key, R.string.floating_assistant_approval)
        }
    }

    private fun unsupportedCard(key: String, title: Int) =
        hostCard(key, title, context.getString(R.string.floating_assistant_inline_unavailable), emptyList())

    private fun buildSshApproval(key: String, request: FloatingSshRequest): FloatingPendingInteraction {
        val details = mutableListOf(request.target)
        val decline = action("decline", R.string.floating_execution_cancel, false) { JSONObject().put("type", "decline") }
        when (val verification = request.verification) {
            FloatingSshVerification.Ready -> Unit
            is FloatingSshVerification.FirstUse -> details += listOf(
                context.getString(R.string.floating_ssh_host_first_use), verification.fingerprint,
            )
            is FloatingSshVerification.Changed -> {
                details += listOf(
                    context.getString(R.string.floating_ssh_host_changed),
                    context.getString(R.string.floating_ssh_fingerprint_saved, verification.trusted),
                    context.getString(R.string.floating_ssh_fingerprint_observed, verification.observed),
                )
                return hostCard(key, R.string.floating_execution_ssh_title, details, listOf(decline))
            }
        }
        val username = field("username", R.string.floating_ssh_username, "plain", request.username, "nonblank")
        val authentication = request.authentication
        val secret = when (authentication) {
            is FloatingSshAuthentication.Key -> field("secret", R.string.floating_ssh_key_passphrase, "secret")
            is FloatingSshAuthentication.Password -> field("secret", R.string.floating_ssh_password, "secret",
                required = if (authentication.status == FloatingSshPassword.Saved) null else "nonempty",
            ).apply {
                when (val status = authentication.status) {
                    FloatingSshPassword.Saved -> put("help", context.getString(R.string.floating_ssh_saved_password))
                    is FloatingSshPassword.Unavailable -> put("help", status.message)
                    else -> Unit
                }
            }
        }
        val remember = if (authentication is FloatingSshAuthentication.Password && authentication.status.canRemember)
            JSONObject().put("id", "remember").put("label", context.getString(R.string.floating_ssh_remember_password))
        else null
        val connect = action("accept", R.string.floating_ssh_connect, true, result = request::accept)
        return hostCard(key, R.string.floating_execution_ssh_title, details, listOf(decline, connect),
            form(listOf(username, secret), remember))
    }

    private fun hostCard(key: String, title: Int, description: String, actions: List<Action>) =
        hostCard(key, title, listOf(description), actions)

    private fun hostCard(key: String, title: Int, details: List<String>, actions: List<Action>,
        body: JSONObject = form(),
    ): FloatingPendingInteraction {
        val label = context.getString(R.string.floating_assistant_approval)
        return FloatingPendingInteraction(key, JSONObject().put("type", "waiting").put("key", key)
            .put("label", label).put("title", context.getString(title)).put("details", JSONArray(details))
            .put("body", body).put("actions", JSONArray(actions.map(Action::json))).put("permissions", JSONArray()),
            actions.associate { it.id to it.decide })
    }

    private fun buildPhoneControl(key: String, call: JSONObject): FloatingPendingInteraction {
        val description = when (call.getString("type")) {
            "adb" -> context.getString(R.string.floating_assistant_phone_adb)
            "shizuku" -> context.getString(R.string.floating_assistant_phone_shizuku,
                if (call.getString("product") == "sui") "Sui" else "Shizuku", call.getString("identity"))
            else -> error("未知手机操控权限")
        }
        val actions = listOf(
            action("decline", R.string.floating_assistant_deny, false) { JSONObject().put("decision", "decline") },
            action("accept", R.string.floating_assistant_allow, true) { JSONObject().put("decision", "accept") },
        )
        return hostCard(key, R.string.floating_assistant_approval, description, actions)
    }

    private class McpField(val id: String, val projection: JSONObject, val read: (JSONObject) -> Any?)

    private fun mcpFields(schema: JSONObject): List<McpField>? {
        val properties = if (schema.isNull("properties")) JSONObject() else schema.getJSONObject("properties")
        val required = schema.optJSONArray("required")?.values().orEmpty()
        return properties.keys().asSequence().toList().map { id ->
            val field = properties.getJSONObject(id)
            val name = field.string("title") ?: id
            val mandatory = id in required
            val type = field.getString("type")
            val options = when (type) {
                "array" -> mcpOptions(field.optJSONObject("items") ?: return null) ?: return null
                "string" -> mcpOptions(field)
                else -> null
            }
            val view = when (type) {
                "string" -> if (options == null) text(id, name, field.optString("format") == "password", mandatory)
                    .put("initial", if (field.optString("format") == "password") "" else field.optString("default", ""))
                    else choices(id, name, "choice", options, mandatory)
                "array" -> choices(id, name, "multiple", checkNotNull(options), mandatory)
                "number", "integer" -> text(id, name, false, mandatory).put("style", type)
                    .put("placeholder", context.getString(R.string.floating_assistant_number))
                    .put("invalidMessage", context.getString(R.string.floating_assistant_number))
                "boolean" -> JSONObject().put("id", id).put("label", name).put("type", "toggle")
                else -> return null
            }
            field.string("description")?.let { view.put("help", it) }
            McpField(id, view) { values ->
                if (type == "boolean") values.optBoolean(id, false)
                else if (type == "array") {
                    val selected = values.optJSONArray(id) ?: JSONArray()
                    require(selected.length() > 0 || !mandatory) { "MCP 表单缺少必填内容" }
                    val allowed = checkNotNull(options).map { it.getString("value") }
                    require(selected.values().all { it in allowed }) { "MCP 表单选项已失效" }
                    selected
                } else values.string(id)?.let { value ->
                    when (type) {
                        "integer" -> value.toDouble().also { require(it.isFinite() && it % 1.0 == 0.0) }
                        "number" -> value.toDouble().also { require(it.isFinite()) }
                        else -> value.also { require(options == null || options.any { item -> item.getString("value") == it }) }
                    }
                }.also { if (mandatory) require(it != null) { "MCP 表单缺少必填内容" } }
            }
        }
    }

    private fun mcpOptions(schema: JSONObject): List<JSONObject>? {
        schema.optJSONArray("enum")?.let { entries ->
            return entries.values().map { value -> JSONObject().put("value", value.toString()).put("label", value.toString()) }
        }
        val alternatives = schema.optJSONArray("anyOf") ?: schema.optJSONArray("oneOf") ?: return null
        return alternatives.objects().map { option ->
            val value = if (option.isNull("const")) option.getString("title") else option.get("const").toString()
            JSONObject().put("value", value).put("label", option.string("title") ?: value)
        }
    }

    private fun action(id: String, label: Int, positive: Boolean, icon: String = if (positive) "check" else "close",
        labelArgs: List<String> = emptyList(),
        result: (JSONObject) -> JSONObject,
    ) = Action(id, JSONObject().put("id", id).put("label", context.getString(label, *labelArgs.toTypedArray()))
        .put("type", if (positive) "submit" else "cancel").put("icon", icon), result)

    private fun form(fields: List<JSONObject> = emptyList(), footerToggle: JSONObject? = null) = JSONObject()
        .put("type", "form").put("fields", JSONArray(fields)).put("footerToggle", footerToggle ?: JSONObject.NULL)

    private fun field(id: String, label: Int, style: String, initial: String = "", required: String? = null) = JSONObject()
        .put("type", "text").put("id", id).put("label", context.getString(label)).put("style", style)
        .put("required", required ?: JSONObject.NULL).put("initial", initial)

    private fun text(id: String, label: String, secret: Boolean, required: Boolean) = JSONObject()
        .put("type", "text").put("id", id).put("label", label).put("style", if (secret) "secret" else "plain")
        .put("required", if (required) "nonblank" else JSONObject.NULL).put("initial", "")

    private fun choice(id: String, label: String, options: List<JSONObject>, required: Boolean) = JSONObject()
        .put("type", "choice").put("id", id).put("label", label).put("required", required)
        .put("options", JSONArray(options.map { option ->
            val value = option.getString("label")
            JSONObject().put("value", value).put("label", value).put("description", option.opt("description"))
        }))

    private fun choices(id: String, label: String, type: String, options: List<JSONObject>, required: Boolean) = JSONObject()
        .put("type", type).put("id", id).put("label", label).put("required", required).put("options", JSONArray(options))

    private fun JSONObject.string(key: String): String? = (opt(key) as? String)?.takeIf(String::isNotBlank)
    private fun JSONArray.objects() = List(length(), ::getJSONObject)
    private fun JSONArray.values() = List(length(), ::get)
}
