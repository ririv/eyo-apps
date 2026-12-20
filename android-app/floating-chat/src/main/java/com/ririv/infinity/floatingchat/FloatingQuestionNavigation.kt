package com.ririv.infinity.floatingchat

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.nativecomposer.NativeControlButton
import com.ririv.infinity.nativecomposer.NativeIcon

@Composable
internal fun FloatingQuestionNavigation(
    index: Int,
    count: Int,
    colors: ComposerPalette,
    enabled: Boolean,
    showPage: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        QuestionArrow(R.string.floating_question_previous, "arrow-left", enabled && index > 0, colors) {
            showPage(index - 1)
        }
        BasicText(
            stringResource(R.string.floating_question_position, index + 1, count),
            style = TextStyle(color = colors.secondary, fontSize = 13.sp),
        )
        QuestionArrow(R.string.floating_question_next, "arrow-right", enabled && index < count - 1, colors) {
            showPage(index + 1)
        }
    }
}

@Composable
private fun QuestionArrow(
    label: Int,
    icon: String,
    enabled: Boolean,
    colors: ComposerPalette,
    onClick: () -> Unit,
) {
    NativeControlButton(
        stringResource(label),
        enabled = enabled,
        modifier = Modifier.size(48.dp).alpha(if (enabled) 1f else .45f),
        onClick = onClick,
    ) {
        NativeIcon(icon, colors.secondary, Modifier.size(17.dp))
    }
}
