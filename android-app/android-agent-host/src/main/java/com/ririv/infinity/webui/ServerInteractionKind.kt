package com.ririv.infinity.webui

import org.json.JSONObject

/** Classifies restorable app-server requests for both live events and snapshots. */
enum class ServerInteractionKind {
    COMMAND_APPROVAL,
    FILE_APPROVAL,
    PERMISSION_APPROVAL,
    USER_INPUT,
    MCP_FORM,
    MCP_URL;

    internal companion object {
        fun classify(method: String, params: JSONObject?): ServerInteractionKind? = when (method) {
            "item/commandExecution/requestApproval" -> COMMAND_APPROVAL
            "item/fileChange/requestApproval" -> FILE_APPROVAL
            "item/permissions/requestApproval" -> PERMISSION_APPROVAL
            "item/tool/requestUserInput" -> USER_INPUT
            "mcpServer/elicitation/request" -> when (params?.optString("mode")) {
                "form", "openai/form" -> MCP_FORM
                "url" -> MCP_URL
                else -> null
            }
            else -> null
        }
    }
}
