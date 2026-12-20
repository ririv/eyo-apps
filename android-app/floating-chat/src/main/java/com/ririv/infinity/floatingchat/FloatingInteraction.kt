package com.ririv.infinity.floatingchat

import org.json.JSONArray
import org.json.JSONObject

internal sealed interface FloatingReply {
    data object Idle : FloatingReply
    data class Awaiting(val id: Long, val key: String) : FloatingReply
}

internal sealed interface FloatingAttention {
    data object None : FloatingAttention
    data class Waiting(
        val key: String,
        val label: String,
        val title: String,
        val details: List<String>,
        val body: FloatingInteractionBody,
        val actions: List<FloatingAction>,
        val permissions: List<FloatingPermissionGroup>,
        val command: FloatingCommandPreview?,
    ) : FloatingAttention

    companion object {
        fun parse(value: JSONObject): FloatingAttention = when (value.getString("type")) {
            "none" -> None
            "waiting" -> Waiting(
                value.getString("key"),
                value.getString("label"),
                value.getString("title"),
                value.getJSONArray("details").read { getString(it) },
                FloatingInteractionBody.parse(value.getJSONObject("body")),
                value.getJSONArray("actions").read { FloatingAction.parse(getJSONObject(it)) },
                value.getJSONArray("permissions").read { FloatingPermissionGroup.parse(getJSONObject(it)) },
                if (value.isNull("command")) null else FloatingCommandPreview.parse(value.getJSONObject("command")),
            )
            else -> error("未知浮窗待办状态")
        }
    }
}

internal data class FloatingCommandPreview(
    val text: String,
    val cwd: String?,
    val launchText: String? = null,
) {
    companion object {
        fun parse(value: JSONObject) = FloatingCommandPreview(
            value.getString("text"),
            if (value.isNull("cwd")) null else value.getString("cwd"),
            if (value.isNull("launchText")) null else value.getString("launchText"),
        )
    }
}

internal sealed interface FloatingInteractionBody {
    val fields: List<FloatingField>

    data class Form(
        override val fields: List<FloatingField>,
        val footerToggle: FooterToggle?,
    ) : FloatingInteractionBody
    data class Questionnaire(val first: Page, val remaining: List<Page>) : FloatingInteractionBody {
        val pages: List<Page> = listOf(first) + remaining
        override val fields: List<FloatingField> = pages.flatMap(Page::fields)
    }

    data class Page(val fields: List<FloatingField>)
    data class FooterToggle(val id: String, val label: String)

    companion object {
        fun parse(value: JSONObject): FloatingInteractionBody = when (value.getString("type")) {
            "form" -> {
                val footer = value.get("footerToggle")
                Form(value.readFields(), if (footer === JSONObject.NULL) null else {
                    val toggle = value.getJSONObject("footerToggle")
                    FooterToggle(toggle.getString("id"), toggle.getString("label"))
                })
            }
            "questionnaire" -> {
                val pages = value.getJSONArray("pages").read { Page(getJSONObject(it).readFields()) }
                Questionnaire(pages.first(), pages.drop(1))
            }
            else -> error("未知浮窗表单布局")
        }

        private fun JSONObject.readFields(): List<FloatingField> =
            getJSONArray("fields").read { FloatingField.parse(getJSONObject(it)) }
    }
}

internal data class FloatingPermissionGroup(
    val kind: Kind,
    val name: String,
    val label: String,
    val entries: List<String>,
) {
    enum class Kind(val drawable: Int) {
        NETWORK(R.drawable.interaction_globe),
        READ(R.drawable.interaction_folder_read),
        WRITE(R.drawable.interaction_folder_write),
        DENY(R.drawable.interaction_ban),
    }

    companion object {
        fun parse(value: JSONObject) = FloatingPermissionGroup(
            when (value.getString("kind")) {
                "network" -> Kind.NETWORK
                "read" -> Kind.READ
                "write" -> Kind.WRITE
                "deny" -> Kind.DENY
                else -> error("未知权限类别")
            },
            value.getString("name"),
            value.getString("label"),
            value.getJSONArray("entries").read { getString(it) },
        )
    }
}

internal data class FloatingOption(val value: String, val label: String, val description: String?) {
    companion object {
        fun parse(value: JSONObject) = FloatingOption(
            value.getString("value"), value.getString("label"), value.stringOrNull("description"),
        )
    }
}

internal sealed interface FloatingField {
    val id: String
    val label: String
    val help: String?

    sealed interface Style {
        data object PLAIN : Style
        data object MULTILINE : Style
        data object SECRET : Style
        data class Numeric(val kind: Kind, val placeholder: String, val invalidMessage: String) : Style {
            enum class Kind { NUMBER, INTEGER }
        }
    }
    enum class Required { NONEMPTY, NONBLANK }
    data class Text(
        override val id: String, override val label: String, override val help: String?,
        val style: Style, val initial: String, val required: Required?,
    ) : FloatingField
    data class Choice(
        override val id: String, override val label: String, override val help: String?,
        val options: List<FloatingOption>, val required: Boolean,
    ) : FloatingField
    data class Multiple(
        override val id: String, override val label: String, override val help: String?,
        val options: List<FloatingOption>, val required: Boolean,
    ) : FloatingField
    data class Toggle(override val id: String, override val label: String, override val help: String?) : FloatingField

    companion object {
        fun parse(value: JSONObject): FloatingField {
            val id = value.getString("id")
            val label = value.getString("label")
            val help = value.stringOrNull("help")
            fun options() = value.getJSONArray("options").read { FloatingOption.parse(getJSONObject(it)) }
            return when (value.getString("type")) {
                "text" -> Text(id, label, help, when (value.getString("style")) {
                    "plain" -> Style.PLAIN
                    "multiline" -> Style.MULTILINE
                    "secret" -> Style.SECRET
                    "number", "integer" -> Style.Numeric(
                        if (value.getString("style") == "integer") Style.Numeric.Kind.INTEGER
                        else Style.Numeric.Kind.NUMBER,
                        value.getString("placeholder"),
                        value.getString("invalidMessage"),
                    )
                    else -> error("未知浮窗输入样式")
                }, value.getString("initial"), when (value.stringOrNull("required")) {
                    null -> null
                    "nonempty" -> Required.NONEMPTY
                    "nonblank" -> Required.NONBLANK
                    else -> error("未知浮窗必填规则")
                })
                "choice" -> Choice(id, label, help, options(), value.getBoolean("required"))
                "multiple" -> Multiple(id, label, help, options(), value.getBoolean("required"))
                "toggle" -> Toggle(id, label, help)
                else -> error("未知浮窗输入控件")
            }
        }
    }
}

internal data class FloatingAction(
    val id: String,
    val label: String,
    val intent: Intent,
    val icon: FloatingActionIcon,
) {
    enum class Intent { CANCEL, SUBMIT, UTILITY }
    companion object {
        fun parse(value: JSONObject) = FloatingAction(
            value.getString("id"), value.getString("label"), when (value.getString("type")) {
                "cancel" -> Intent.CANCEL
                "submit" -> Intent.SUBMIT
                "utility" -> Intent.UTILITY
                else -> error("未知浮窗待办操作")
            },
            FloatingActionIcon.parse(value.getString("icon")),
        )
    }
}

/** 原生只渲染共享待办投影选好的图标，不解析审批 ID。 */
internal enum class FloatingActionIcon(val key: String, val drawable: Int) {
    CONFIRM("check", R.drawable.interaction_check),
    CLOSE("close", R.drawable.interaction_close),
    INTERRUPT("stop", R.drawable.interaction_stop),
    OPEN_LINK("external-link", R.drawable.interaction_external_link),
    STRICT_TURN("shield-check", R.drawable.interaction_shield_check),
    SESSION("check-check", R.drawable.interaction_check_check),
    COMMAND_RULE("terminal", R.drawable.interaction_terminal),
    NETWORK_ALLOW("globe", R.drawable.interaction_globe),
    NETWORK_BLOCK("ban", R.drawable.interaction_ban);

    companion object {
        fun parse(key: String): FloatingActionIcon =
            entries.firstOrNull { it.key == key } ?: error("未知浮窗待办图标")
    }
}

private inline fun <T> JSONArray.read(readValue: JSONArray.(Int) -> T): List<T> =
    List(length()) { readValue(it) }

private fun JSONObject.stringOrNull(name: String): String? = if (isNull(name)) null else getString(name)
