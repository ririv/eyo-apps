package com.ririv.infinity.virtualdisplay

/** 原生控制端可交给本机历史的失败类别；异常文字仍仅交给原调用方。 */
class AndroidControlFailure(val reason: Reason, message: String) : IllegalStateException(message) {
    enum class Reason { AUTHORIZATION_REQUIRED, CONNECTION_UNAVAILABLE, SCREENSHOT_REQUIRED, SCREENSHOT_UNAVAILABLE, UNSUPPORTED }
}
