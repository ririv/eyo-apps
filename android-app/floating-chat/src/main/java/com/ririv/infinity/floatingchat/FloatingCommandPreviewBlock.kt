package com.ririv.infinity.floatingchat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.nativecomposer.NativeIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface CommandHighlight {
    data object Loading : CommandHighlight
    data class Ready(val spans: List<ShellSpan>) : CommandHighlight
    data object Unavailable : CommandHighlight
}

@Composable
internal fun FloatingCommandPreviewBlock(
    command: FloatingCommandPreview,
    colors: ComposerPalette,
    code: FloatingCommandPalette,
    expansion: MutableTransitionState<Boolean>,
    onToggle: () -> Unit,
) {
    val expanded = expansion.targetState
    val rotation by animateFloatAsState(if (expanded) 0f else -90f, tween(200), label = "command-chevron")
    Column(Modifier.fillMaxWidth()) {
        // 按钮只留箭头和文字。折叠时不挂载命令正文，也不提前启动高亮。
        Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClick = onToggle).padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NativeIcon("down", colors.secondary, Modifier.size(14.dp).graphicsLayer { rotationZ = rotation })
            BasicText(stringResource(if (expanded) R.string.floating_command_collapse else R.string.floating_command_expand),
                style = TextStyle(color = colors.secondary, fontSize = 12.sp, fontWeight = FontWeight.Medium))
        }
        AnimatedVisibility(expansion, enter = floatingDetailEnter, exit = floatingDetailExit) {
            FloatingCommandBody(command, colors, code)
        }
    }
}

@Composable
private fun FloatingCommandBody(command: FloatingCommandPreview, colors: ComposerPalette, code: FloatingCommandPalette) {
    var showLaunchText by remember(command.launchText) { mutableStateOf(false) }
    val highlight by key(command.text) {
        produceState<CommandHighlight>(CommandHighlight.Loading) {
            value = try {
                withContext(Dispatchers.Default) {
                    CommandHighlight.Ready(ShellSpan.decode(NativeShellHighlight.highlight(command.text), command.text.length))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                CommandHighlight.Unavailable
            } catch (_: LinkageError) {
                CommandHighlight.Unavailable
            }
        }
    }
    val highlighted = remember(command.text, highlight, code) {
        buildAnnotatedString {
            append(command.text)
            for ((start, end, token) in (highlight as? CommandHighlight.Ready)?.spans.orEmpty()) {
                addStyle(SpanStyle(color = code.syntax.getValue(token),
                    fontWeight = FontWeight.Bold.takeIf { token == ShellToken.KEYWORD || token == ShellToken.TITLE }),
                    start, end)
            }
        }
    }
    SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(highlighted, Modifier.fillMaxWidth().background(code.background, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
                style = TextStyle(color = code.foreground, fontSize = 12.sp, lineHeight = 19.2.sp,
                    fontFamily = FontFamily.Monospace, lineBreak = LineBreak.Simple))
            if (highlight == CommandHighlight.Unavailable) BasicText(
                stringResource(R.string.floating_command_highlight_unavailable),
                style = TextStyle(color = colors.secondary, fontSize = 11.sp),
            )
            command.cwd?.let {
                BasicText(stringResource(R.string.floating_command_directory, it),
                    style = TextStyle(color = colors.secondary, fontSize = 12.sp))
            }
            command.launchText?.let { launchText ->
                Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button) { showLaunchText = !showLaunchText }.padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    NativeIcon("down", colors.secondary, Modifier.size(14.dp).graphicsLayer {
                        rotationZ = if (showLaunchText) 0f else -90f
                    })
                    BasicText(stringResource(R.string.floating_command_launch_text),
                        style = TextStyle(color = colors.secondary, fontSize = 12.sp))
                }
                if (showLaunchText) {
                    BasicText(launchText, Modifier.fillMaxWidth().background(code.background, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                        style = TextStyle(color = code.foreground, fontSize = 12.sp, lineHeight = 19.2.sp,
                            fontFamily = FontFamily.Monospace, lineBreak = LineBreak.Simple))
                }
            }
        }
    }
}
