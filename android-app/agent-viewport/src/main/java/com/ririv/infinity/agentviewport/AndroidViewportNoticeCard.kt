package com.ririv.infinity.agentviewport

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal val AndroidViewportNotice.titleRes: Int
    get() = when (this) {
        is AndroidViewportNotice.Closed -> R.string.agent_viewport_android_task_closed
        is AndroidViewportNotice.OnPrimary -> R.string.agent_viewport_android_task_on_primary
        is AndroidViewportNotice.OnOtherDisplay -> R.string.agent_viewport_android_task_on_other_display
        is AndroidViewportNotice.Unconfirmed -> R.string.agent_viewport_android_task_unknown
    }

@Composable
internal fun AndroidViewportNoticeCard(
    notice: AndroidViewportNotice,
    colors: AgentViewportWindowColors,
    enabled: Boolean,
    restore: (() -> Unit)?,
    dismiss: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(colors.surface).padding(14.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.widthIn(max = 320.dp),
            color = colors.foreground.copy(alpha = 0.06f),
            contentColor = colors.foreground,
            shape = MaterialTheme.shapes.medium,
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(notice.titleRes), style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                if (notice is AndroidViewportNotice.OnPrimary && restore != null) {
                    Text(stringResource(R.string.agent_viewport_android_task_on_primary_hint),
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    TextButton(onClick = restore, enabled = enabled) {
                        Text(stringResource(R.string.agent_viewport_move_back))
                    }
                } else if (notice is AndroidViewportNotice.Closed) {
                    TextButton(onClick = dismiss, enabled = enabled) {
                        Text(stringResource(R.string.agent_viewport_android_task_dismiss))
                    }
                }
            }
        }
    }
}
