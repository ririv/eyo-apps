package com.ririv.infinity.floatingchat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.nativecomposer.NativeControlButton

@Composable
internal fun FloatingPermissionSummary(
    groups: List<FloatingPermissionGroup>,
    colors: ComposerPalette,
    disclosure: MutableTransitionState<FloatingPermissionGroup.Kind?>,
    onPermissionClick: (FloatingPermissionGroup.Kind) -> Unit,
) {
    val transition = rememberTransition(disclosure, label = "permission-details")
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            groups.forEach { group -> key(group.kind) {
                val active = group.kind == disclosure.targetState
                val foreground = if (active) colors.text else colors.secondary
                NativeControlButton(
                    group.label,
                    modifier = Modifier.size(48.dp).clip(shape)
                        .background(if (active) colors.border else Color.Transparent)
                        .semantics { role = Role.Button; selected = active },
                    onClick = { onPermissionClick(group.kind) },
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.clearAndSetSemantics { },
                    ) {
                        Image(
                            painterResource(group.kind.drawable),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            colorFilter = ColorFilter.tint(foreground),
                        )
                        BasicText(
                            group.entries.size.toString(),
                            style = TextStyle(color = foreground, fontSize = 11.sp),
                        )
                    }
                }
            } }
        }
        transition.AnimatedContent(
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                (fadeIn(tween(140)) togetherWith fadeOut(tween(100))).using(
                    SizeTransform { _, _ -> tween(200, easing = FastOutSlowInEasing) },
                )
            },
        ) { kind ->
            val expanded = groups.find { it.kind == kind }
            if (expanded == null) {
                Box(Modifier.fillMaxWidth())
            } else {
                Column(
                    Modifier.fillMaxWidth().padding(top = 4.dp).background(colors.border, shape)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BasicText(expanded.name, style = TextStyle(color = colors.text, fontSize = 12.sp,
                        fontWeight = FontWeight.Medium))
                    expanded.entries.forEach {
                        BasicText(it, style = TextStyle(color = colors.secondary, fontSize = 12.sp))
                    }
                }
            }
        }
    }
}
