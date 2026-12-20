package com.ririv.infinity.webui

import android.content.Context
import com.ririv.infinity.R
import org.json.JSONArray
import org.json.JSONObject

/** Groups the rules of the requested profile; the reply keeps the original profile. */
internal data class FloatingPermissionDetails(val groups: JSONArray, val complete: Boolean) {
    private enum class Kind(val wire: String, val label: Int) {
        NETWORK("network", R.string.floating_permission_network),
        READ("read", R.string.floating_permission_read),
        WRITE("write", R.string.floating_permission_write),
        DENY("deny", R.string.floating_permission_deny),
    }

    companion object {
        fun read(context: Context, profile: JSONObject?): FloatingPermissionDetails {
            val rules = Kind.entries.associateWith { mutableListOf<String>() }
            var complete = true
            profile?.takeUnless { it.isNull("network") }?.getJSONObject("network")?.let { network ->
                when (network.opt("enabled")) {
                    true -> rules.getValue(Kind.NETWORK) += context.getString(R.string.floating_permission_network_allow)
                    false -> rules.getValue(Kind.NETWORK) += context.getString(R.string.floating_permission_network_deny)
                    null, JSONObject.NULL -> Unit
                    else -> complete = false
                }
            }
            profile?.takeUnless { it.isNull("fileSystem") }?.getJSONObject("fileSystem")?.let { fs ->
                val entries = fs.optJSONArray("entries")
                if ((entries == null || entries.length() == 0) &&
                    listOf("read", "write").any { (fs.optJSONArray(it)?.length() ?: 0) > 0 }
                ) {
                    // 只展示协议的 entries；不靠旧字段推导授权。
                    complete = false
                }
                if (entries != null) for (index in 0 until entries.length()) {
                    val entry = entries.getJSONObject(index)
                    val target = target(context, entry.getJSONObject("path"))
                    val kind = Kind.entries.firstOrNull { it.wire == entry.getString("access") && it != Kind.NETWORK }
                    if (kind != null && target != null) rules.getValue(kind) += target else complete = false
                }
            }
            return FloatingPermissionDetails(JSONArray(Kind.entries.mapNotNull { kind ->
                rules.getValue(kind).takeIf { it.isNotEmpty() }?.let { entries ->
                    val name = context.getString(kind.label)
                    JSONObject().put("kind", kind.wire).put("name", name)
                        .put("label", "$name · ${entries.size}").put("entries", JSONArray(entries))
                }
            }), complete)
        }

        private fun target(context: Context, path: JSONObject): String? = when (path.getString("type")) {
            "path" -> path.getString("path")
            "glob_pattern" -> context.getString(R.string.floating_permission_glob, path.getString("pattern"))
            "special" -> path.getJSONObject("value").let { special ->
                val subpath = special.optString("subpath", "").takeUnless { special.isNull("subpath") || it.isEmpty() }
                when (special.getString("kind")) {
                    "root" -> "/"
                    "minimal" -> context.getString(R.string.floating_permission_minimal)
                    "project_roots" -> context.getString(R.string.floating_permission_project_roots).let {
                        if (subpath == null) it else "$it/$subpath"
                    }
                    "tmpdir" -> "TMPDIR"
                    "slash_tmp" -> "/tmp"
                    "unknown" -> special.getString("path").let { if (subpath == null) it else "$it/$subpath" }
                    else -> null
                }
            }
            else -> null
        }
    }
}
