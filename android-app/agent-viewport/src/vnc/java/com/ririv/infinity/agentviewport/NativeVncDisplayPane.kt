package com.ririv.infinity.agentviewport

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ririv.infinity.vncviewer.VncCredentials
import com.ririv.infinity.vncviewer.VncDesktopView
import com.ririv.infinity.vncviewer.VncMacDesktop
import com.ririv.infinity.vncviewer.VncPointerMode
import com.ririv.infinity.vncviewer.VncQuality
import com.ririv.infinity.vncviewer.VncQualityState
import com.ririv.infinity.vncviewer.VncSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.roundToInt

internal val vncDisplayPaneFactory: VncDisplayPaneFactory? = VncDisplayPaneFactory(::NativeVncDisplayPane)

internal class NativeVncDisplayPane(
    private val target: AgentVncTarget,
    private val openTransport: suspend () -> AgentVncTransport,
    private val approvedByProfile: Boolean,
    private val onConnected: () -> Unit,
    private val onConnectionLost: () -> Unit,
    private val onDisconnected: () -> Unit,
) : VncDisplayPane {
    private sealed interface Connection {
        data object Pending : Connection
        data object Inspecting : Connection
        class AwaitingApproval(val offer: VncAuthenticationOffer, val login: Login) : Connection
        data object Disconnected : Connection
        data class Failed(
            val mode: DesktopMode,
            val detail: String?,
            val retryLogin: RetryLogin = RetryLogin.PROFILE,
        ) : Connection
        class Connecting(val session: VncSession, val mode: DesktopMode) : Connection
        class Live(val session: VncSession, val mode: DesktopMode) : Connection {
            var ready by mutableStateOf(false)
            var quality by mutableStateOf(VncQualityState.UNAVAILABLE)
        }
    }

    private sealed interface Login {
        data object Manual : Login
        data class ReuseSsh(val username: String) : Login
    }

    private enum class DesktopMode { SHARED, VIRTUAL, HIGH_PERFORMANCE }
    private enum class RetryLogin { PROFILE, MANUAL }

    private var connection by mutableStateOf<Connection>(Connection.Pending)
    private var transport: AgentVncTransport? = null
    private var negotiatedAuthentication: AgentVncAuthentication? = null
    override val isLive get() = connection is Connection.Live

    override fun matches(requested: AgentVncTarget): Boolean =
        target.host.equals(requested.host, ignoreCase = true) &&
            target.port == requested.port && target.route == requested.route &&
            (requested.authentication == AgentVncAuthentication.AUTO ||
                requested.authentication == target.authentication ||
                requested.authentication == negotiatedAuthentication)
    private var pending: Job? = null
    private var viewer: VncDesktopView? = null
    private var pointerMode by mutableStateOf(VncPointerMode.DIRECT)
    private val inputMutex = Mutex()
    private var observedGeometry: AgentVncGeometry? = null
    override val presentedViewSize = MutableStateFlow<Size?>(null)

    override fun createView(context: Context): View = ComposeView(context).apply {
        setContent {
            Surface(
                modifier = Modifier.fillMaxSize().onSizeChanged {
                    presentedViewSize.value = Size(it.width, it.height)
                },
            ) {
                when (val current = connection) {
                    Connection.Pending, Connection.Inspecting, is Connection.AwaitingApproval, is Connection.Connecting -> Notice(R.string.agent_viewport_vnc_connecting)
                    is Connection.Failed -> Notice(current.mode.failureLabel)
                    Connection.Disconnected -> Notice(R.string.agent_viewport_vnc_disconnected)
                    is Connection.Live -> Desktop(current)
                }
            }
        }
    }

    @Composable
    override fun ProfileDesktop(onDismiss: () -> Unit) {
        val active = connection as? Connection.Live ?: return
        BackHandler(onBack = onDismiss)
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) { Desktop(active) }
        }
    }

    @Composable
    private fun Notice(label: Int) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(label), modifier = Modifier.padding(20.dp))
        }
    }

    @Composable
    override fun ConnectionCard(onDismiss: () -> Unit) {
        val current = connection
        if (current is Connection.Live || current == Connection.Disconnected) return
        val config = LocalConfiguration.current
        val virtual = with(LocalDensity.current) {
            virtualDesktopFor(Size(config.screenWidthDp.dp.roundToPx(), config.screenHeightDp.dp.roundToPx()))
        }
        var password by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        var mode by remember { mutableStateOf(DesktopMode.SHARED) }
        val awaiting = current as? Connection.AwaitingApproval
        val offer = awaiting?.offer
        val reuse = awaiting?.login as? Login.ReuseSsh
        val mac = offer?.authentication == AgentVncAuthentication.MAC_ACCOUNT
        val canUseHighPerformance = offer?.offersMacDesktop == true && target.route == AgentVncRoute.Direct
        LaunchedEffect(Unit) { if (approvedByProfile && connection == Connection.Pending) inspect() }
        val address = if (':' in target.host) "[${target.host}]:${target.port}" else "${target.host}:${target.port}"
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.agent_viewport_vnc_title)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(address, style = MaterialTheme.typography.titleMedium)
                    if (target.route is AgentVncRoute.Ssh) {
                        Text(stringResource(R.string.agent_viewport_vnc_over_ssh), style = MaterialTheme.typography.bodySmall)
                    }
                    if (current == Connection.Pending) {
                        Text(stringResource(R.string.agent_viewport_vnc_authorize))
                    } else if (current == Connection.Inspecting || current is Connection.Connecting) {
                        Text(stringResource(R.string.agent_viewport_vnc_connecting))
                    } else if (current is Connection.Failed) {
                        val fallbackLabel = if (current.retryLogin == RetryLogin.MANUAL)
                            R.string.agent_viewport_vnc_ssh_login_failed else current.mode.failureLabel
                        Text(current.detail ?: stringResource(fallbackLabel), color = MaterialTheme.colorScheme.error)
                    } else {
                        if (offer?.offersMacDesktop == true) {
                            Column {
                                FilterChip(selected = mode == DesktopMode.SHARED, onClick = { mode = DesktopMode.SHARED },
                                    label = { Text(stringResource(R.string.agent_viewport_vnc_shared_desktop)) })
                                FilterChip(selected = mode == DesktopMode.VIRTUAL, onClick = { mode = DesktopMode.VIRTUAL },
                                    label = { Text(stringResource(R.string.agent_viewport_vnc_virtual_desktop)) })
                                FilterChip(
                                    selected = mode == DesktopMode.HIGH_PERFORMANCE,
                                    onClick = { mode = DesktopMode.HIGH_PERFORMANCE },
                                    enabled = canUseHighPerformance,
                                    label = { Text(stringResource(R.string.agent_viewport_vnc_high_performance)) },
                                )
                            }
                            if (!canUseHighPerformance) {
                                Text(stringResource(R.string.agent_viewport_vnc_high_performance_direct_only),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            if (mode == DesktopMode.VIRTUAL) {
                                Text(stringResource(R.string.agent_viewport_vnc_virtual_size, virtual.width, virtual.height))
                            }
                            if (mode == DesktopMode.HIGH_PERFORMANCE) {
                                Text(stringResource(R.string.agent_viewport_vnc_high_performance_requirements),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            if (mode != DesktopMode.SHARED) {
                                Text(stringResource(R.string.agent_viewport_vnc_virtual_display_notice),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (reuse != null) {
                            Text(stringResource(R.string.agent_viewport_vnc_ssh_login, reuse.username))
                        } else {
                            if (mac) {
                                OutlinedTextField(
                                    value = username, onValueChange = { username = it },
                                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                                    label = { Text(stringResource(R.string.agent_viewport_vnc_username)) },
                                )
                            }
                            OutlinedTextField(
                                value = password, onValueChange = { password = it },
                                modifier = Modifier.fillMaxWidth(), singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                visualTransformation = PasswordVisualTransformation(),
                                label = { Text(stringResource(R.string.agent_viewport_vnc_password)) },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                if (current == Connection.Pending) {
                    Button(onClick = ::inspect) { Text(stringResource(R.string.agent_viewport_vnc_continue)) }
                }
                if (current is Connection.Failed) {
                    Button(onClick = ::inspect) { Text(stringResource(R.string.agent_viewport_vnc_retry)) }
                }
                if (current is Connection.AwaitingApproval) Button(
                    enabled = (mode != DesktopMode.HIGH_PERFORMANCE || canUseHighPerformance) &&
                        (reuse != null || (password.isNotEmpty() && (!mac || username.isNotBlank()))),
                    onClick = {
                        if (connection !== current) return@Button
                        val desktop = when (mode) {
                            DesktopMode.SHARED -> VncMacDesktop.Shared
                            DesktopMode.VIRTUAL -> virtual
                            DesktopMode.HIGH_PERFORMANCE -> VncMacDesktop.HighPerformance
                        }
                        if (reuse != null) {
                            connectUsingSsh(current, desktop, mode)
                        } else {
                            val credentials = if (mac) VncCredentials.MacAccount(username.trim(), password, desktop)
                                else VncCredentials.VncPassword(password)
                            password = ""
                            connect(credentials, mode)
                        }
                    },
                ) {
                    Text(stringResource(if (reuse == null) R.string.agent_viewport_vnc_connect
                        else R.string.agent_viewport_vnc_connect_reusing_ssh))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.agent_viewport_vnc_decline)) }
            },
        )
    }

    private fun inspect() {
        val previous = connection
        if (previous != Connection.Pending && previous !is Connection.Failed) return
        val retryLogin = (previous as? Connection.Failed)?.retryLogin ?: RetryLogin.PROFILE
        connection = Connection.Inspecting
        pending = CoroutineScope(Dispatchers.Main.immediate).launch {
            var opened: AgentVncTransport? = null
            try {
                val candidate = openTransport()
                opened = candidate
                val approval = withContext(Dispatchers.IO) {
                    val offer = candidate.inspect(target)
                    val username = if (retryLogin == RetryLogin.PROFILE && offer.offersMacDesktop)
                        (candidate as? AgentVncTransport.Ssh)?.macLogin?.invoke()?.username else null
                    Connection.AwaitingApproval(offer, username?.let(Login::ReuseSsh) ?: Login.Manual)
                }
                transport = candidate
                negotiatedAuthentication = approval.offer.authentication
                opened = null
                connection = approval
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                connection = Connection.Failed(DesktopMode.SHARED, error.localizedMessage, retryLogin)
            } finally {
                opened?.close()
            }
        }
    }

    private fun releaseTransport() {
        val active = transport
        transport = null
        active?.close()
    }

    private fun connectUsingSsh(current: Connection.AwaitingApproval, desktop: VncMacDesktop, mode: DesktopMode) {
        val active = checkNotNull(transport as? AgentVncTransport.Ssh)
        connection = Connection.Inspecting
        pending = CoroutineScope(Dispatchers.Main.immediate).launch {
            val login = withContext(Dispatchers.IO) { active.macLogin() }
            if (login == null) {
                connection = Connection.AwaitingApproval(current.offer, Login.Manual)
                return@launch
            }
            connect(VncCredentials.MacAccount(login.username, login.password, desktop), mode, RetryLogin.MANUAL)
        }
    }

    private fun connect(
        credentials: VncCredentials,
        mode: DesktopMode,
        retryLogin: RetryLogin = RetryLogin.PROFILE,
    ) {
        val session = try {
            val socketPath = when (val active = checkNotNull(transport)) {
                AgentVncTransport.Direct -> null
                is AgentVncTransport.Ssh -> active.socketPath
            }
            VncSession(target.host, target.port, credentials, socketPath)
        } catch (error: IllegalStateException) {
            releaseTransport()
            val detail = error.message.takeIf { mode == DesktopMode.HIGH_PERFORMANCE }
            connection = Connection.Failed(mode, detail, retryLogin)
            return
        }
        val attempt = Connection.Connecting(session, mode)
        connection = attempt
        pending = CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                session.awaitFirstImage()
                connection = Connection.Live(session, mode)
                onConnected()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IllegalStateException) {
                val detail = error.message.takeIf { mode == DesktopMode.HIGH_PERFORMANCE }
                session.close()
                releaseTransport()
                connection = Connection.Failed(mode, detail, retryLogin)
            }
        }
    }

    @Composable
    private fun Desktop(active: Connection.Live) {
        Column(Modifier.fillMaxSize().imePadding()) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { context ->
                    VncDesktopView(
                        context, active.session,
                        firstFrame = { active.ready = true },
                        failed = { message -> connectionLost(active, message) },
                        qualityChanged = { active.quality = it },
                    ).also { viewer = it }
                },
                update = { it.pointerMode = pointerMode },
                onRelease = { if (viewer === it) viewer = null },
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!active.ready) {
                    Text(stringResource(R.string.agent_viewport_vnc_connecting), modifier = Modifier.weight(1f, fill = false))
                } else {
                    TextButton(onClick = {
                        pointerMode = when (pointerMode) {
                            VncPointerMode.DIRECT -> VncPointerMode.TRACKPAD
                            VncPointerMode.TRACKPAD -> VncPointerMode.DIRECT
                        }
                    }) {
                        Text(stringResource(when (pointerMode) {
                            VncPointerMode.DIRECT -> R.string.agent_viewport_vnc_trackpad
                            VncPointerMode.TRACKPAD -> R.string.agent_viewport_vnc_direct_pointer
                        }))
                    }
                    TextButton(onClick = { viewer?.showKeyboard() }) {
                        Text(stringResource(R.string.agent_viewport_vnc_keyboard))
                    }
                    if (active.quality != VncQualityState.UNAVAILABLE) {
                        QualityMenu(active.quality) { viewer?.requestQuality(it) }
                    }
                }
                TextButton(onClick = onDisconnected) {
                    Text(stringResource(R.string.agent_viewport_vnc_disconnect))
                }
            }
        }
    }

    @Composable
    private fun QualityMenu(state: VncQualityState, select: (VncQuality) -> Unit) {
        var expanded by remember { mutableStateOf(false) }
        Box {
            val current = state.current
            TextButton(enabled = current != null, onClick = { expanded = true }) {
                Text(stringResource(current?.label ?: R.string.agent_viewport_vnc_quality_switching))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                VncQuality.entries.forEach { quality ->
                    DropdownMenuItem(text = { Text(stringResource(quality.label)) }, enabled = quality != current, onClick = {
                        expanded = false
                        select(quality)
                    })
                }
                if (state.rejected) {
                    Text(stringResource(R.string.agent_viewport_vnc_quality_rejected), modifier = Modifier.padding(12.dp))
                }
            }
        }
    }

    private val VncQuality.label: Int
        get() = when (this) {
            VncQuality.ORIGINAL -> R.string.agent_viewport_vnc_quality_original
            VncQuality.REDUCED -> R.string.agent_viewport_vnc_quality_reduced
        }

    override fun status(): AgentVncStatus = when (val current = connection) {
        Connection.Pending, Connection.Inspecting, is Connection.AwaitingApproval -> AgentVncStatus.AwaitingApproval
        Connection.Disconnected -> AgentVncStatus.Failed("用户已断开 VNC 连接")
        is Connection.Connecting -> AgentVncStatus.Connecting
        is Connection.Failed -> AgentVncStatus.Failed(current.detail ?: when (current.mode) {
            DesktopMode.SHARED -> "VNC 连接失败"
            DesktopMode.VIRTUAL -> "Mac 未建立虚拟桌面会话"
            DesktopMode.HIGH_PERFORMANCE -> "Mac 未建立高性能桌面会话"
        })
        is Connection.Live -> if (current.ready) {
            viewer?.geometry()?.let { AgentVncStatus.Connected(AgentVncGeometry(it.id, it.width, it.height)) }
                ?: AgentVncStatus.Connecting
        } else AgentVncStatus.Connecting
    }

    private val DesktopMode.failureLabel: Int
        get() = when (this) {
            DesktopMode.SHARED -> R.string.agent_viewport_vnc_failed
            DesktopMode.VIRTUAL -> R.string.agent_viewport_vnc_virtual_failed
            DesktopMode.HIGH_PERFORMANCE -> R.string.agent_viewport_vnc_high_performance_failed
        }

    private fun virtualDesktopFor(viewport: Size): VncMacDesktop.Virtual {
        val width = minOf(viewport.width, (viewport.height.toLong() * 8 / 5).toInt(), 1920).coerceAtLeast(800)
        val evenWidth = width and 1.inv()
        val height = (evenWidth * 5 / 8) and 1.inv()
        return VncMacDesktop.Virtual(evenWidth, height)
    }

    override fun capture(): AgentVncSnapshot {
        val before = requireGeometry()
        val bitmap = checkNotNull(viewer?.snapshot()) { "VNC 画面尚不可读取" }
        if ((status() as? AgentVncStatus.Connected)?.geometry != before) {
            bitmap.recycle()
            error("VNC 画布已变化，请重新截图")
        }
        observedGeometry = before
        return AgentVncSnapshot(before, bitmap)
    }

    override suspend fun input(command: AgentVncInput, requireScope: () -> Unit) = inputMutex.withLock {
        requireScope()
        val active = checkNotNull(connection as? Connection.Live) { "VNC 尚未连接" }
        val session = active.session
        val geometry = requireGeometry()
        if (command is AgentVncInput.Pointer) {
            check(observedGeometry == geometry && command.geometryId == geometry.id) {
                "请先取得本次 VNC 画布的截图，再发送鼠标操作"
            }
        }
        when (command) {
            is AgentVncInput.Tap -> {
                session.pointer(command.point, geometry, command.button.mask)
                session.pointer(command.point, geometry, 0)
            }
            is AgentVncInput.Drag -> {
                var last = command.from
                session.pointer(last, geometry, AgentVncButton.LEFT.mask)
                try {
                    val steps = ((command.durationMs + 15) / 16).coerceAtMost(120)
                    for (step in 1..steps) {
                        val elapsed = command.durationMs.toLong() * step / steps
                        val previous = command.durationMs.toLong() * (step - 1) / steps
                        delay(elapsed - previous)
                        requireScope()
                        check(requireGeometry() == geometry && connection === active) { "VNC 画布已变化，请重新截图" }
                        val fraction = step.toFloat() / steps
                        last = AgentVncPoint(
                            command.from.x + (command.to.x - command.from.x) * fraction,
                            command.from.y + (command.to.y - command.from.y) * fraction,
                        )
                        session.pointer(last, geometry, AgentVncButton.LEFT.mask)
                    }
                } finally {
                    // 即使会话切换或工具取消，也释放此连接上已经按下的鼠标键。
                    session.sendPointer(last.pixelX(geometry), last.pixelY(geometry), 0)
                }
            }
            is AgentVncInput.Scroll -> repeat(abs(command.steps)) {
                session.pointer(command.point, geometry, if (command.steps > 0) 16 else 8)
                session.pointer(command.point, geometry, 0)
            }
            is AgentVncInput.Key -> {
                check(session.key(command.keysym, true)) { "无法发送 VNC 按键" }
                check(session.key(command.keysym, false)) { "无法释放 VNC 按键" }
            }
            is AgentVncInput.Text -> check(session.text(command.text)) { "无法发送 VNC 文本" }
        }
    }

    private fun requireGeometry(): AgentVncGeometry =
        checkNotNull((status() as? AgentVncStatus.Connected)?.geometry) { "VNC 画面尚未就绪" }

    private fun VncSession.pointer(point: AgentVncPoint, geometry: AgentVncGeometry, mask: Int) {
        check(sendPointer(point.pixelX(geometry), point.pixelY(geometry), mask)) { "无法发送 VNC 鼠标事件" }
    }

    private fun AgentVncPoint.pixelX(geometry: AgentVncGeometry) = (x * (geometry.width - 1)).roundToInt()
    private fun AgentVncPoint.pixelY(geometry: AgentVncGeometry) = (y * (geometry.height - 1)).roundToInt()

    private fun connectionLost(active: Connection.Live, message: String) {
        if (connection !== active) return
        val detail = message.takeIf { active.mode == DesktopMode.HIGH_PERFORMANCE }
        active.session.close()
        releaseTransport()
        observedGeometry = null
        connection = Connection.Failed(active.mode, detail)
        onConnectionLost()
    }

    override fun captureSnapshot(callback: (Bitmap?) -> Unit) {
        callback(if (connection is Connection.Live) viewer?.snapshot() else null)
    }

    override fun dispose() {
        pending?.cancel()
        pending = null
        when (val current = connection) {
            is Connection.Live -> current.session.close()
            is Connection.Connecting -> current.session.close()
            else -> Unit
        }
        releaseTransport()
        connection = Connection.Disconnected
        observedGeometry = null
        viewer = null
        presentedViewSize.value = null
    }
}
