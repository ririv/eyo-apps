package com.ririv.infinity.floatingchat

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.nativecomposer.NativeControlButton
import com.ririv.infinity.nativecomposer.NativeIcon
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
internal fun FloatingInteractionCard(
    request: FloatingAttention.Waiting,
    colors: ComposerPalette,
    pendingColor: Color,
    enabled: Boolean,
    permission: MutableTransitionState<FloatingPermissionGroup.Kind?>,
    commandExpansion: MutableTransitionState<Boolean>,
    commandColors: FloatingCommandPalette,
    onCommandToggle: () -> Unit,
    onPermissionClick: (FloatingPermissionGroup.Kind) -> Unit,
    respond: (FloatingAction, JSONObject) -> Unit,
) = key(request.key) {
    // 请求更替即清空；口令和答复不进入草稿或 Android 状态恢复。
    val text = remember { mutableStateMapOf<String, String>() }
    val choices = remember { mutableStateMapOf<String, Set<String>>() }
    val toggles = remember { mutableStateMapOf<String, Boolean>() }
    val fields = request.body.fields
    val pages = (request.body as? FloatingInteractionBody.Questionnaire)?.pages
    val footerToggle = (request.body as? FloatingInteractionBody.Form)?.footerToggle
    var pageIndex by remember { mutableIntStateOf(0) }
    val pageFields = if (pages == null) fields else pages[pageIndex].fields
    val actions = if (pages == null || pageIndex == pages.lastIndex) request.actions
        else request.actions.filter { it.intent != FloatingAction.Intent.SUBMIT }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val valid = fields.all { it.isComplete(text[it.id], choices[it.id]) }
    fun values(): JSONObject = JSONObject().apply {
        fields.forEach { field ->
            when (field) {
                is FloatingField.Text -> put(field.id, text[field.id] ?: field.initial)
                is FloatingField.Choice -> choices[field.id]?.firstOrNull()?.let { put(field.id, it) }
                is FloatingField.Multiple -> choices[field.id]?.let { put(field.id, JSONArray(it.toList())) }
                is FloatingField.Toggle -> toggles[field.id]?.let { put(field.id, it) }
            }
        }
        footerToggle?.let { put(it.id, toggles[it.id] == true) }
    }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
        Row(
            Modifier.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NativeIcon("clock", pendingColor, Modifier.size(16.dp))
            BasicText(request.title, style = TextStyle(color = colors.text, fontSize = 14.sp,
                fontWeight = FontWeight.Medium))
        }
        val pageScroll = key(pageIndex) { rememberScrollState() }
        Column(Modifier.fillMaxWidth().heightIn(max = 208.dp)
            .floatingCardScrollIndicator(pageScroll, colors.muted).verticalScroll(pageScroll)
            .padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            request.details.forEach {
                BasicText(it, style = TextStyle(color = colors.secondary, fontSize = 13.sp))
            }
            request.command?.let { FloatingCommandPreviewBlock(it, colors, commandColors, commandExpansion, onCommandToggle) }
            pageFields.forEach { field -> key(field.id) {
                val value = (field as? FloatingField.Text)?.let { text[it.id] ?: it.initial }
                val numeric = (field as? FloatingField.Text)?.style as? FloatingField.Style.Numeric
                val invalidMessage = if (numeric != null && value != null && numeric.hasInvalidValue(value))
                    numeric.invalidMessage else null
                if (field !is FloatingField.Toggle) Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicText(field.label, Modifier.weight(1f).alignByBaseline(),
                        style = TextStyle(color = colors.secondary, fontSize = 13.sp))
                    invalidMessage?.let {
                        BasicText(it, Modifier.alignByBaseline().clearAndSetSemantics {},
                            style = TextStyle(color = pendingColor, fontSize = 12.sp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                field.help?.let { BasicText(it, style = TextStyle(color = colors.muted, fontSize = 12.sp)) }
                when (field) {
                    is FloatingField.Text -> {
                        val secret = field.style == FloatingField.Style.SECRET
                        val multiline = field.style == FloatingField.Style.MULTILINE
                        val input = text[field.id] ?: field.initial
                        BasicTextField(input, { if (field.allowsEdit(it)) text[field.id] = it },
                            modifier = Modifier.fillMaxWidth().semantics {
                                contentDescription = field.label
                                if (input.isEmpty() && numeric != null) stateDescription = numeric.placeholder
                                invalidMessage?.let { error(it) }
                            }
                                .background(colors.border, RoundedCornerShape(8.dp)).padding(10.dp),
                            enabled = enabled, singleLine = !multiline, maxLines = if (multiline) 4 else 1,
                            textStyle = TextStyle(color = colors.text, fontSize = 14.sp),
                            cursorBrush = SolidColor(colors.accent),
                            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                            keyboardOptions = KeyboardOptions(keyboardType = when (field.style) {
                                FloatingField.Style.SECRET -> KeyboardType.Password
                                is FloatingField.Style.Numeric -> when (field.style.kind) {
                                    FloatingField.Style.Numeric.Kind.NUMBER -> KeyboardType.Decimal
                                    FloatingField.Style.Numeric.Kind.INTEGER -> KeyboardType.Number
                                }
                                else -> KeyboardType.Text
                            }),
                            decorationBox = { inner ->
                                Box {
                                    if (input.isEmpty() && numeric != null) BasicText(
                                        numeric.placeholder,
                                        Modifier.clearAndSetSemantics {},
                                        style = TextStyle(color = colors.muted, fontSize = 14.sp),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    inner()
                                }
                            })
                    }
                    is FloatingField.Choice -> field.options.forEach { option ->
                        val selected = option.value in choices[field.id].orEmpty()
                        InteractionChoice(option, selected, enabled, colors) {
                            choices[field.id] = if (selected) emptySet() else setOf(option.value)
                        }
                    }
                    is FloatingField.Multiple -> field.options.forEach { option ->
                        val selection = choices[field.id].orEmpty()
                        val selected = option.value in selection
                        InteractionChoice(option, selected, enabled, colors) {
                            choices[field.id] = if (selected) selection - option.value else selection + option.value
                        }
                    }
                    is FloatingField.Toggle -> {
                        val selected = toggles[field.id] == true
                        InteractionChoice(FloatingOption(field.id, field.label, null), selected, enabled, colors) {
                            toggles[field.id] = !selected
                        }
                    }
                }
            } }
            // 明细随卡片正文滚动，审批按钮仍在固定操作区。
            if (request.permissions.isNotEmpty()) {
                FloatingPermissionSummary(request.permissions, colors, permission, onPermissionClick)
            }
        }
        val leading: (@Composable () -> Unit)? = when {
            pages != null && pages.size > 1 -> ({
                FloatingQuestionNavigation(pageIndex, pages.size, colors, enabled) { next ->
                    focusManager.clearFocus()
                    keyboard?.hide()
                    pageIndex = next
                }
            })
            footerToggle != null -> ({
                FloatingFooterCheckbox(footerToggle.label, toggles[footerToggle.id] == true, enabled, colors) {
                    toggles[footerToggle.id] = it
                }
            })
            else -> null
        }
        if (actions.isNotEmpty() || leading != null) {
            FloatingInteractionActions(actions, colors, enabled, valid, leading) { action ->
                respond(action, if (action.intent == FloatingAction.Intent.SUBMIT) values() else JSONObject())
            }
        }
    }
}

@Composable
private fun FloatingInteractionActions(
    actions: List<FloatingAction>,
    colors: ComposerPalette,
    enabled: Boolean,
    valid: Boolean,
    leading: (@Composable () -> Unit)?,
    respond: (FloatingAction) -> Unit,
) {
    val primary = actions.firstOrNull { it.id == "turn" || it.id == "accept" || it.id == "submit" }
    var rowX by remember { mutableFloatStateOf(0f) }
    var hint by remember { mutableStateOf<FloatingTooltipAnchor?>(null) }
    val scroll = rememberScrollState()
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(2_200)
            hint = null
        }
    }
    LaunchedEffect(scroll.isScrollInProgress) {
        if (scroll.isScrollInProgress) hint = null
    }
    Box(Modifier.fillMaxWidth().onGloballyPositioned { rowX = it.positionInRoot().x }) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) Box(Modifier.weight(1f)) { leading() }
            Row(Modifier.horizontalScroll(scroll)) {
                actions.forEach { action -> key(action.id) {
                    var buttonX by remember { mutableStateOf<Float?>(null) }
                    val submit = action.intent == FloatingAction.Intent.SUBMIT
                    val available = enabled && (!submit || valid)
                    val highlighted = action == primary && submit
                    NativeControlButton(
                        action.label,
                        enabled = available,
                        modifier = Modifier.size(48.dp).alpha(if (available) 1f else .55f)
                            .onGloballyPositioned { buttonX = it.boundsInRoot().center.x }
                            .semantics { role = Role.Button },
                        onLongClick = {
                            buttonX?.let { hint = FloatingTooltipAnchor(action.label, (it - rowX).roundToInt()) }
                        },
                        onClick = {
                            hint = null
                            respond(action)
                        },
                    ) {
                        Box(Modifier.size(36.dp).background(if (highlighted) colors.accent else colors.border,
                            RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                            Image(
                                painter = painterResource(action.icon.drawable),
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                                colorFilter = ColorFilter.tint(if (highlighted) colors.accentText else colors.secondary),
                            )
                        }
                    }
                } }
            }
        }
        hint?.let { FloatingActionTooltip(it, colors, Modifier.matchParentSize()) }
    }
}

@Composable
private fun InteractionChoice(
    option: FloatingOption, checked: Boolean, enabled: Boolean, colors: ComposerPalette, select: () -> Unit,
) {
    NativeControlButton(option.label, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp)
        .semantics { selected = checked }
        .clip(RoundedCornerShape(8.dp)).background(if (checked) colors.accent.copy(alpha = .16f) else colors.border),
        onClick = select) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                BasicText(option.label, style = TextStyle(color = colors.text, fontSize = 13.sp))
                option.description?.let { BasicText(it, style = TextStyle(color = colors.muted, fontSize = 12.sp)) }
            }
            if (checked) NativeIcon("check", colors.accent, Modifier.size(16.dp))
        }
    }
}
