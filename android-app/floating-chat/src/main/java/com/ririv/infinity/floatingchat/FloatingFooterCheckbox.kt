package com.ririv.infinity.floatingchat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.nativecomposer.NativeIcon

@Composable
internal fun FloatingFooterCheckbox(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    colors: ComposerPalette,
    onCheckedChange: (Boolean) -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        Modifier.heightIn(min = 48.dp).alpha(if (enabled) 1f else .55f)
            .toggleable(
                value = checked,
                interactionSource = null,
                indication = null,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(17.dp).then(
                if (checked) Modifier.background(colors.accent, shape)
                else Modifier.border(1.dp, colors.secondary, shape),
            ),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) NativeIcon("check", colors.accentText, Modifier.size(13.dp))
        }
        BasicText(label, style = TextStyle(color = colors.secondary, fontSize = 13.sp))
    }
}
