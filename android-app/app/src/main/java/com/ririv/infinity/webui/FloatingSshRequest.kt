package com.ririv.infinity.webui

import org.json.JSONObject

internal sealed interface FloatingSshVerification {
    data object Ready : FloatingSshVerification
    data class FirstUse(val fingerprint: String) : FloatingSshVerification
    data class Changed(val trusted: String, val observed: String) : FloatingSshVerification
}

internal sealed interface FloatingSshPassword {
    data object Saved : FloatingSshPassword
    data object NotSaved : FloatingSshPassword
    data object Unsupported : FloatingSshPassword
    data class Unavailable(val message: String) : FloatingSshPassword

    val canRemember get() = this == Saved || this == NotSaved
}

internal sealed interface FloatingSshAuthentication {
    data class Password(val status: FloatingSshPassword) : FloatingSshAuthentication
    data class Key(val path: String) : FloatingSshAuthentication
}

/** The Rust host owns verification, saved credentials and the connection. */
internal class FloatingSshRequest private constructor(
    val target: String,
    val username: String,
    val verification: FloatingSshVerification,
    val authentication: FloatingSshAuthentication,
) {
    fun accept(values: JSONObject): JSONObject {
        check(verification !is FloatingSshVerification.Changed) { "主机指纹已变化" }
        val user = values.getString("username").trim()
        require(user.isNotBlank()) { "SSH 用户名不能为空" }
        val secret = values.getString("secret")
        val reply = when (authentication) {
            is FloatingSshAuthentication.Key -> JSONObject().put("type", "privateKeyFile")
                .put("path", authentication.path).put("passphrase", secret.takeUnless(String::isEmpty))
            is FloatingSshAuthentication.Password -> if (secret.isEmpty()) {
                require(authentication.status == FloatingSshPassword.Saved && user == username) {
                    "请输入与当前用户名对应的 SSH 密码"
                }
                JSONObject().put("type", "savedPassword")
            } else {
                JSONObject().put("type", "password").put("password", secret)
                    .put("remember", authentication.status.canRemember && values.optBoolean("remember"))
            }
        }
        return JSONObject().put("type", "connect").put("username", user).put("authentication", reply)
    }

    companion object {
        fun parse(request: JSONObject): FloatingSshRequest {
            require(request.getString("type") == "connect") { "未知 SSH 确认类型" }
            val profile = request.getJSONObject("profile")
            val host = profile.getString("host")
            val endpoint = "${if (':' in host && !host.startsWith("[")) "[$host]" else host}:${profile.getInt("port")}"
            val target = if (profile.isNull("displayName")) endpoint else profile.getString("displayName").trim()
                .takeUnless { it.isEmpty() || it == endpoint }?.let { "$it · $endpoint" } ?: endpoint
            val username = if (profile.isNull("username")) "" else profile.getString("username")
            val verification = request.getJSONObject("verification")
            fun fingerprint(name: String) = verification.getJSONObject(name).getString("sha256Fingerprint").also {
                require(it.isNotBlank()) { "SSH 主机指纹不能为空" }
            }
            val verified = when (verification.getString("type")) {
                "ready" -> FloatingSshVerification.Ready
                "confirmFirstUse" -> FloatingSshVerification.FirstUse(fingerprint("observed"))
                "hostKeyChanged" -> FloatingSshVerification.Changed(fingerprint("trusted"), fingerprint("observed"))
                else -> error("未知 SSH 主机验证状态")
            }
            val authentication = profile.getJSONObject("authentication")
            val auth = when (authentication.getString("type")) {
                "privateKeyFile" -> FloatingSshAuthentication.Key(authentication.getString("path"))
                "password" -> {
                    val status = request.getJSONObject("passwordStatus")
                    FloatingSshAuthentication.Password(when (status.getString("type")) {
                        "saved" -> FloatingSshPassword.Saved
                        "notSaved" -> FloatingSshPassword.NotSaved
                        "unsupported" -> FloatingSshPassword.Unsupported
                        "unavailable" -> FloatingSshPassword.Unavailable(status.getString("message"))
                        else -> error("未知 SSH 密码状态")
                    })
                }
                else -> error("未知 SSH 认证方式")
            }
            return FloatingSshRequest(target, username, verified, auth)
        }
    }
}
