package com.ririv.infinity.nativecomposer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt

@Composable
internal fun NativeMainComposer(host: NativeComposerHost) {
    val editor = (host.attachment as? NativeComposerHost.Attachment.Shown)?.editor
    DisposableEffect(editor?.id, editor?.presentation?.visible) {
        onDispose { host.clearMainBounds() }
    }
    if (
        editor == null ||
            editor.presentation.variant != ComposerVariant.MAIN ||
            !editor.presentation.visible
    )
        return
    Box(Modifier.fillMaxSize()) {
        ComposerContent(
            host,
            editor,
            Modifier.align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp)
                .padding(bottom = 8.dp)
                .widthIn(max = 768.dp)
                .fillMaxWidth()
                .graphicsLayer { translationY = -host.imeBottom.toFloat() }
                .onGloballyPositioned { host.mainBounds(it.boundsInWindow()) },
        )
    }
}

private sealed interface ComposerMenu {
    data object Closed : ComposerMenu

    data class Open(val ids: List<String>) : ComposerMenu
}

@Composable
internal fun ComposerContent(
    host: NativeComposerHost,
    editor: NativeComposerHost.Editor,
    modifier: Modifier = Modifier,
) {
    val config = editor.presentation
    val palette = config.colors
    val compact = config.variant == ComposerVariant.COMPACT
    var menu by remember(editor.id) { mutableStateOf<ComposerMenu>(ComposerMenu.Closed) }
    val anchors = remember(editor.id) { mutableMapOf<String, LayoutCoordinates>() }
    fun anchor(item: ComposerControl) = Modifier.onGloballyPositioned {
        anchors[item.label.id] = it
    }
    fun closeMenu() {
        (menu as? ComposerMenu.Open)?.ids?.lastOrNull()?.let { host.action(editor, "dismiss:$it") }
        menu = ComposerMenu.Closed
    }
    fun select(item: ComposerControl, path: List<String> = emptyList()) {
        when (item) {
            is ComposerControl.Action -> {
                host.action(editor, item.label.id)
                if (!item.keepMenu) closeMenu()
            }
            is ComposerControl.Menu -> {
                menu = ComposerMenu.Open(path + item.label.id)
                host.action(editor, "open:${item.label.id}")
            }
            is ComposerControl.Info -> Unit
        }
    }
    fun primary() {
        if (config.busy) return
        val item = if (editor.value.text.isBlank()) config.empty else config.filled
        if (item?.label?.enabled == true) select(item)
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) { editor.windowFocused = windowFocused }
    LaunchedEffect(config.visible) {
        if (!config.visible) {
            focusManager.clearFocus()
            closeMenu()
        }
    }
    if (!config.visible) return
    LaunchedEffect(editor.focusVersion) {
        if (editor.focusVersion > 0) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    val density = LocalDensity.current.density
    val shape = RoundedCornerShape(18.dp)
    val surface =
        if (config.embedded) Modifier
        else
            Modifier.shadow(4.dp, shape)
                .background(palette.glass, shape)
                .border(1.dp, palette.border, shape)
    Column(
        modifier
            .then(surface)
            .clip(shape)
            .onSizeChanged { host.measured(editor, it.height, density) }
            .padding(horizontal = 12.dp, vertical = if (compact) 8.dp else 10.dp)
    ) {
        val top = config.controls.filter { it.label.section == ComposerSection.TOP }
        if (top.isNotEmpty())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                top.forEach { item ->
                    Control(
                        item,
                        palette,
                        Modifier.weight(1f).then(anchor(item)),
                        onClick = { select(item) },
                    )
                }
            }
        val suggestions = config.controls.filter { it.label.section == ComposerSection.SUGGESTION }
        if (suggestions.isNotEmpty())
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                suggestions.forEach { item ->
                    Control(item, palette, anchor(item), onClick = { select(item) })
                }
            }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicTextField(
                value = editor.value,
                onValueChange = { host.edited(editor, it) },
                modifier =
                    Modifier.weight(1f)
                        .heightIn(min = 40.dp, max = if (compact) 72.dp else 200.dp)
                        .focusRequester(focus)
                        .onFocusChanged { host.focused(editor, it.isFocused) }
                        .semantics { contentDescription = editor.label }
                        .onPreviewKeyEvent { event ->
                            if (
                                event.key == Key.Enter &&
                                    !event.isShiftPressed &&
                                    editor.value.composition == null
                            ) {
                                if (event.type == KeyEventType.KeyDown) primary()
                                true
                            } else false
                        }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                textStyle = TextStyle(color = palette.text, fontSize = 16.sp, lineHeight = 20.sp),
                cursorBrush = SolidColor(palette.accent),
                maxLines = if (compact) 3 else 8,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { primary() }),
                visualTransformation =
                    VisualTransformation { text ->
                        val annotated = AnnotatedString.Builder(text)
                        host.mentions(editor).forEach {
                            annotated.addStyle(
                                SpanStyle(background = palette.accent.copy(alpha = .1f)),
                                it.start,
                                it.end,
                            )
                        }
                        TransformedText(annotated.toAnnotatedString(), OffsetMapping.Identity)
                    },
                decorationBox = { inner ->
                    Box {
                        if (editor.value.text.isEmpty())
                            BasicText(
                                editor.placeholder,
                                style =
                                    TextStyle(
                                        color = palette.muted,
                                        fontSize = 16.sp,
                                        lineHeight = 20.sp,
                                    ),
                            )
                        inner()
                    }
                },
            )
            if (compact) PrimaryButton(config, editor.value.text.isNotBlank(), ::primary)
        }
        if (!compact)
            Row(
                Modifier.fillMaxWidth().height(44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                config.controls
                    .filter { it.label.section == ComposerSection.TOOLBAR }
                    .forEach { item ->
                        Control(
                            item,
                            palette,
                            (if (item.label.id == "models") Modifier.weight(1f) else Modifier).then(
                                anchor(item)
                            ),
                            onClick = { select(item) },
                        )
                    }
                if (config.controls.none { it.label.id == "models" }) Spacer(Modifier.weight(1f))
                if (editor.value.text.isNotBlank())
                    config.secondary?.let {
                        Control(it, palette, anchor(it), onClick = { select(it) })
                    }
                PrimaryButton(config, editor.value.text.isNotBlank(), ::primary)
            }
    }
    val open = menu as? ComposerMenu.Open
    if (open != null) {
        var items = config.controls
        var active: ComposerControl.Menu? = null
        for (id in open.ids) {
            active = items.filterIsInstance<ComposerControl.Menu>().find { it.label.id == id }
            items = active?.items ?: emptyList()
        }
        LaunchedEffect(active) { if (active == null) closeMenu() }
        if (active != null) {
            BackHandler { closeMenu() }
            NativeMenuSurface(
                palette,
                anchor = { checkNotNull(anchors[open.ids.first()]).boundsInWindow() },
                onDismiss = ::closeMenu,
            ) {
                items.forEach { item ->
                    Control(
                        item,
                        palette,
                        Modifier.fillMaxWidth(),
                        menu = true,
                        onClick = { select(item, open.ids) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PrimaryButton(config: ComposerPresentation, filled: Boolean, onClick: () -> Unit) {
    val action = if (filled) config.filled else config.empty
    val enabled = !config.busy && action?.label?.enabled == true
    NativeControlButton(
        action?.label?.label ?: config.filled.label.label,
        enabled,
        // 不可发送时用中性色，主题色只留给真正可点的主操作。
        Modifier.size(40.dp)
            .background(
                if (enabled) config.colors.accent else config.colors.border,
                RoundedCornerShape(50),
            ),
        onClick,
    ) {
        val symbol = action?.label?.icon ?: config.filled.label.icon
        val color = if (enabled) config.colors.accentText else config.colors.muted
        val glyph = ComposerPrimaryGlyph.fromSymbol(symbol)
        when {
            glyph != null -> MorphingComposerIcon(glyph, color, Modifier.size(21.dp))
            symbol != null -> NativeIcon(symbol, color, Modifier.size(19.dp))
        }
    }
}

@Composable
private fun Control(
    item: ComposerControl,
    palette: ComposerPalette,
    modifier: Modifier = Modifier,
    menu: Boolean = false,
    onClick: () -> Unit,
) {
    val label = item.label
    val meter = (item as? ComposerControl.Info)?.meter
    if (menu && meter != null) {
        CapacityMeter(label.label, meter, palette, modifier)
        return
    }
    val enabled = label.enabled && item !is ComposerControl.Info
    NativeControlButton(
        label.label,
        enabled,
        modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (label.selected) palette.border else Color.Transparent)
            .alpha(if (enabled || item is ComposerControl.Info) 1f else .4f),
        onClick,
    ) {
        Row(
            Modifier.padding(horizontal = if (menu) 10.dp else 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            label.icon?.let {
                NativeIcon(
                    it,
                    if (menu) palette.muted else palette.secondary,
                    Modifier.size(if (menu) 15.dp else 20.dp),
                )
            }
            if (menu || label.showLabel || label.icon == null)
                BasicText(
                    label.label,
                    Modifier.weight(1f, fill = false),
                    style =
                        TextStyle(
                            color = palette.text,
                            fontSize = 14.sp,
                            fontWeight = if (menu) FontWeight.Medium else FontWeight.Normal,
                        ),
                    maxLines = if (item is ComposerControl.Info) 6 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            if (item is ComposerControl.Menu && menu)
                NativeIcon("forward", palette.muted, Modifier.size(14.dp))
        }
    }
}

@Composable
private fun CapacityMeter(
    label: String,
    meter: MenuMeter,
    palette: ComposerPalette,
    modifier: Modifier,
) {
    val color = when (meter.tone) {
        MenuMeterTone.ACCENT -> palette.accent.copy(alpha = .75f)
        MenuMeterTone.WARNING -> Color(0xFFF97316)
        MenuMeterTone.CRITICAL -> Color(0xFFEF4444)
    }
    Column(
        modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(
            label,
            style = TextStyle(
                color = palette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            ),
        )
        Box(
            Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(palette.border),
        ) {
            Box(
                Modifier.fillMaxWidth(meter.usedPercent / 100f).fillMaxHeight().background(color),
            )
        }
    }
}

@Composable
fun NativeControlButton(
    label: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier
            .semantics { contentDescription = label }
            .graphicsLayer { alpha = if (pressed) .6f else 1f }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun NativeMenuSurface(
    palette: ComposerPalette,
    anchor: () -> androidx.compose.ui.geometry.Rect,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val position =
        remember(anchor, gap) {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect,
                    windowSize: IntSize,
                    layoutDirection: LayoutDirection,
                    popupContentSize: IntSize,
                ): IntOffset {
                    // 即时读取原生布局坐标，包含 IME 平移；不经 DOM 测量或桥接回传。
                    val trigger = anchor()
                    return IntOffset(
                        trigger.left
                            .roundToInt()
                            .coerceIn(
                                gap,
                                maxOf(gap, windowSize.width - popupContentSize.width - gap),
                            ),
                        (trigger.top.roundToInt() - popupContentSize.height - gap).coerceIn(
                            gap,
                            maxOf(gap, windowSize.height - popupContentSize.height - gap),
                        ),
                    )
                }
            }
        }
    Popup(
        popupPositionProvider = position,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            Modifier.widthIn(min = 192.dp, max = 360.dp)
                .heightIn(max = 480.dp)
                .shadow(4.dp, RoundedCornerShape(12.dp))
                .background(palette.glass, RoundedCornerShape(12.dp))
                .border(1.dp, palette.borderPopover, RoundedCornerShape(12.dp))
                .padding(4.dp)
                .verticalScroll(rememberScrollState()),
            content = content,
        )
    }
}
