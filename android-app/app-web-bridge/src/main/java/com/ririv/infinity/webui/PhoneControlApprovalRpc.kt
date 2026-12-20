package com.ririv.infinity.webui

import com.ririv.infinity.phonecontrol.PhoneControlApproval
import com.ririv.infinity.phonecontrol.PhoneControlDecision
import org.json.JSONObject

/** 将网页答复转交给手机控制模块；待办从会话交互快照读取。 */
class PhoneControlApprovalRpc(private val approval: PhoneControlApproval) {
    fun handle(method: String, params: JSONObject?, id: Any?): String? {
        if (method != "i-platform/phoneControl/approval") return null
        val threadId = requiredStringParam(params, "threadId")
            ?: return createErrorResponse(id, -32602, "缺少会话 ID")
        return when (params?.optString("type")) {
            "decide" -> {
                val requestId = requiredStringParam(params, "requestId")
                    ?: return createErrorResponse(id, -32602, "缺少确认请求 ID")
                val decision = when (params.optString("decision")) {
                    "accept" -> PhoneControlDecision.ACCEPT
                    "decline" -> PhoneControlDecision.DECLINE
                    else -> return createErrorResponse(id, -32602, "无效的确认答复")
                }
                if (!approval.decide(threadId, requestId, decision)) {
                    createErrorResponse(id, -32600, "手机控制授权请求已结束")
                } else createResponse(id)
            }
            else -> createErrorResponse(id, -32601, "未知的手机控制确认操作")
        }
    }
}
