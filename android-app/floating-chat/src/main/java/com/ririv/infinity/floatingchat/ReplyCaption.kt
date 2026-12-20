package com.ririv.infinity.floatingchat

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import org.json.JSONObject

internal enum class ReplyStyle(val wireName: String) {
    BOLD("bold"), ITALIC("italic"), CODE("code");
}

internal data class ReplyRun(val text: String, val styles: Set<ReplyStyle>)

internal sealed interface FloatingCaption {
    val id: String
}

internal data class UserCaption(override val id: String, val text: String) : FloatingCaption

internal enum class ReplyPhase(val wireName: String) {
    STREAMING("streaming"), COMPLETE("complete"),
}

internal sealed interface ReplyUpdate {
    data class Write(val caption: ReplyBubble) : ReplyUpdate
    data class Remove(val id: String) : ReplyUpdate

    companion object {
        fun parse(item: JSONObject): ReplyUpdate {
            val id = item.getString("id")
            return when (val phase = item.getString("phase")) {
                "removed" -> Remove(id)
                else -> Write(ReplyBubble.parse(item, id, requireNotNull(ReplyPhase.entries.firstOrNull {
                    it.wireName == phase
                }) { "未知字幕阶段" }))
            }
        }
    }
}

internal data class ReplyBubble(
    override val id: String, val runs: List<ReplyRun>, val phase: ReplyPhase,
) : FloatingCaption {
    fun annotatedText(): AnnotatedString = buildAnnotatedString {
        for (run in runs) {
            if (run.styles.isEmpty()) append(run.text)
            else withStyle(SpanStyle(
                fontWeight = FontWeight.Bold.takeIf { ReplyStyle.BOLD in run.styles },
                fontStyle = FontStyle.Italic.takeIf { ReplyStyle.ITALIC in run.styles },
                fontFamily = FontFamily.Monospace.takeIf { ReplyStyle.CODE in run.styles },
            )) { append(run.text) }
        }
    }

    companion object {
        internal fun parse(item: JSONObject, id: String, phase: ReplyPhase): ReplyBubble {
            val segments = item.getJSONArray("runs")
            require(segments.length() in 1..120) { "字幕片段数量无效" }
            var length = 0
            val runs = (0 until segments.length()).map { index ->
                val segment = segments.getJSONObject(index)
                val text = segment.getString("text")
                require(text.isNotEmpty() && text.length <= 1024 - length) { "字幕文本长度无效" }
                length += text.length
                val names = segment.getJSONArray("styles")
                require(names.length() <= ReplyStyle.entries.size) { "字幕样式数量无效" }
                val styles = (0 until names.length()).map { styleIndex ->
                    val name = names.getString(styleIndex)
                    requireNotNull(ReplyStyle.entries.firstOrNull { it.wireName == name }) { "未知字幕样式" }
                }.toSet()
                require(styles.size == names.length()) { "字幕样式重复" }
                ReplyRun(text, styles)
            }
            return ReplyBubble(id, runs, phase)
        }
    }
}
