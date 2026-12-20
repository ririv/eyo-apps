package com.ririv.infinity.phonecontrol

import com.ririv.infinity.phonecontrol.PhoneControlHistory.Operation
import org.json.JSONObject

internal data class HistoryAction(val operation: Operation, val detail: PhoneControlHistoryDetail? = null)

internal enum class HistoryScreen { Primary, Display }

internal fun captureScreenAction(request: JSONObject, screen: HistoryScreen): HistoryAction {
    val args = request.optJSONObject("arguments")
    val primary = screen == HistoryScreen.Primary
    return when (request.getString("tool")) {
        "screenshot" -> HistoryAction(if (primary) Operation.PRIMARY_SCREENSHOT else Operation.DISPLAY_SCREENSHOT)
        "ui_tree" -> HistoryAction(if (primary) Operation.PRIMARY_UI_TREE else Operation.DISPLAY_UI_TREE)
        "open" -> { check(!primary); HistoryAction(Operation.DISPLAY_OPEN) }
        "launch" -> {
            check(!primary)
            val component = (args?.opt("component") as? String)?.takeIf { it.isNotBlank() && it.length <= 1024 }
            HistoryAction(Operation.DISPLAY_LAUNCH, component?.let { PhoneControlHistoryDetail.App(it) })
        }
        "touch" -> captureTouch(args, primary)
        "key" -> {
            val code = (args?.opt("keyCode") as? Int)?.takeIf { it in 0..400 }
            val operation = when (code) {
                3 -> if (primary) Operation.PRIMARY_HOME else Operation.DISPLAY_HOME
                4 -> if (primary) Operation.PRIMARY_BACK else Operation.DISPLAY_BACK
                else -> if (primary) Operation.PRIMARY_KEY else Operation.DISPLAY_KEY
            }
            HistoryAction(operation, code?.let { PhoneControlHistoryDetail.Key(it) })
        }
        else -> error("未知的手机屏幕工具")
    }
}

private fun captureTouch(args: JSONObject?, primary: Boolean): HistoryAction {
    fun point(x: String, y: String): PhoneControlHistoryDetail.Point? {
        fun coordinate(key: String) = (args?.opt(key) as? Number)?.toFloat()?.takeIf { it in 0f..1f }
        return PhoneControlHistoryDetail.Point(coordinate(x) ?: return null, coordinate(y) ?: return null)
    }
    val unclassified = HistoryAction(if (primary) Operation.PRIMARY_TOUCH else Operation.DISPLAY_TOUCH)
    val from = point("x", "y") ?: return unclassified
    return when (args?.opt("action")) {
        "tap" -> HistoryAction(
            if (primary) Operation.PRIMARY_TAP else Operation.DISPLAY_TAP, PhoneControlHistoryDetail.Tap(from),
        )
        "swipe" -> {
            val to = point("toX", "toY") ?: return unclassified
            val duration = (args.opt("durationMs") as? Int)?.takeIf { it in 1..5000 } ?: return unclassified
            if (from == to) HistoryAction(
                if (primary) Operation.PRIMARY_LONG_PRESS else Operation.DISPLAY_LONG_PRESS,
                PhoneControlHistoryDetail.LongPress(from, duration),
            ) else HistoryAction(
                if (primary) Operation.PRIMARY_SWIPE else Operation.DISPLAY_SWIPE,
                PhoneControlHistoryDetail.Swipe(from, to, duration),
            )
        }
        else -> unclassified
    }
}
