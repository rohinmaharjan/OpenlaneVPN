package com.quietroute.vpn.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.quietroute.vpn.AppModel
import com.quietroute.vpn.ads.AdCard
import com.quietroute.vpn.ads.Ads
import com.quietroute.vpn.model.ConnectMode
import com.quietroute.vpn.model.DnsChoice
import com.quietroute.vpn.model.Protection
import com.quietroute.vpn.vpn.VpnState
import kotlinx.coroutines.delay
import kotlin.time.Duration

private enum class Phase { Off, Busy, On, Failed }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectScreen(model: AppModel, openLocations: () -> Unit, openDns: () -> Unit) {
    val state by model.engine.state.collectAsStateWithLifecycle()
    val traffic by model.engine.traffic.collectAsStateWithLifecycle()
    val dnsMode = model.mode == ConnectMode.DnsOnly
    val phase = when (state) {
        is VpnState.Connected -> Phase.On
        is VpnState.Connecting, VpnState.Disconnecting -> Phase.Busy
        is VpnState.Failed, is VpnState.Blocked -> Phase.Failed
        VpnState.Disconnected -> Phase.Off
    }

    var seconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state) {
        val s = state
        if (s is VpnState.Connected) while (true) {
            seconds = s.since.elapsedNow().inWholeSeconds
            delay(1000)
        } else seconds = 0
    }

    // The ads build may show a full-screen ad after the user turns the VPN off with this button (see AdRules).
    val activity = LocalActivity.current
    var userSession by remember { mutableStateOf<Duration?>(null) }
    LaunchedEffect(state) {
        val session = userSession
        if (state == VpnState.Disconnected && session != null) {
            userSession = null
            activity?.let { Ads.afterUserDisconnect(it, session) }
        } else if (state is VpnState.Connecting) userSession = null
    }

    Scaffold(
        topBar = { CenterAlignedTopAppBar(title = { Text("Quietroute") }) },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ConnectMode.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = m == model.mode,
                            onClick = { model.updateMode(m) },
                            shape = SegmentedButtonDefaults.itemShape(i, ConnectMode.entries.size),
                        ) { Text(m.label) }
                    }
                }
                AnimatedVisibility(!dnsMode && model.vpnLooksSlow && phase == Phase.Off) {
                    SlowHint { model.updateMode(ConnectMode.DnsOnly) }
                }
                AnimatedVisibility(!dnsMode && model.connectedButNoTraffic && phase == Phase.On) {
                    NoTrafficHint(model::useFastestInstead)
                }
                AnimatedVisibility(dnsMode && (state as? VpnState.Connected)?.lockdown == true) {
                    LockdownHint(model.engine.openSystemVpnSettings)
                }

                Spacer(Modifier.height(28.dp))
                Text(
                    when (phase) {
                        Phase.On -> if (dnsMode) "Secure DNS on" else "Protected"
                        Phase.Busy -> when {
                            state is VpnState.Disconnecting -> "Disconnecting"
                            (state as? VpnState.Connecting)?.paused == true -> "Paused"
                            else -> "Connecting"
                        }
                        Phase.Failed -> if (state is VpnState.Blocked) "Internet blocked" else "Couldn't connect"
                        Phase.Off -> "Not protected"
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    color = when (phase) {
                        Phase.On -> LocalStatusColors.current.protected
                        Phase.Failed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    when (val s = state) {
                        is VpnState.Connected -> formatDuration(seconds)
                        is VpnState.Connecting -> if (s.paused) "No internet until you resume it from the notification" else "${s.step}…"
                        is VpnState.Failed -> s.reason
                        is VpnState.Blocked -> if (s.server == null) "VPN dropped. Internet stays blocked until you reconnect" else "VPN dropped. Kill switch is on, reconnecting…"
                        VpnState.Disconnecting -> if (dnsMode) "Turning off secure DNS…" else "Closing the tunnel…"
                        VpnState.Disconnected -> if (dnsMode) "Encrypts lookups only. Lighter than a full VPN" else "Tap to connect your device"
                    },
                    style = if (state is VpnState.Connected) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(28.dp))
                PowerButton(phase, enabled = model.canConnect, loading = model.loading) {
                    userSession = (state as? VpnState.Connected)?.since?.elapsedNow()
                    model.toggleConnection()
                }
                Spacer(Modifier.height(28.dp))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val on = phase == Phase.On
                    if (dnsMode) {
                        val lookups = traffic.lookups
                        Stat(Modifier.weight(1f), "Lookups", if (!on) "—" else lookups?.toString() ?: formatBytes(traffic.downBytes + traffic.upBytes), Icons.Rounded.SwapVert)
                        Stat(Modifier.weight(1f), "Encryption", if (model.dnsInUse.id == "custom") "Off" else "On", Icons.Rounded.Lock)
                    } else {
                        Stat(Modifier.weight(1f), "Download", if (on) formatBytes(traffic.downBytes) else "—", Icons.Rounded.ArrowDownward)
                        Stat(Modifier.weight(1f), "Upload", if (on) formatBytes(traffic.upBytes) else "—", Icons.Rounded.ArrowUpward)
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (dnsMode) DnsCard(model, openDns) else ServerCard(model, state, openLocations)
                AdCard(Modifier.padding(top = 12.dp))
                Spacer(Modifier.height(24.dp))
                NavigationBarSpacer()
            }
        }
    }
}

@Composable
private fun PowerButton(phase: Phase, enabled: Boolean, loading: Boolean, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val accent by animateColorAsState(
        when (phase) {
            Phase.On -> LocalStatusColors.current.protected
            Phase.Failed -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.primary
        },
        tween(450), label = "accent",
    )
    val onAccent = when (phase) {
        Phase.On -> LocalStatusColors.current.onProtected
        Phase.Failed -> MaterialTheme.colorScheme.onError
        else -> MaterialTheme.colorScheme.onPrimary
    }
    val ring by animateFloatAsState(if (phase == Phase.On) 1f else 0f, tween(600), label = "ring")

    Box(Modifier.size(208.dp), contentAlignment = Alignment.Center) {
        if (phase == Phase.Busy) {
            CircularProgressIndicator(Modifier.size(196.dp), color = accent, strokeWidth = 6.dp, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
        } else {
            CircularProgressIndicator(
                progress = { ring },
                modifier = Modifier.size(196.dp),
                color = accent,
                strokeWidth = 6.dp,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        }
        FilledIconButton(
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                onClick()
            },
            enabled = enabled || phase != Phase.Off,
            modifier = Modifier.size(148.dp),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent, contentColor = onAccent),
        ) {
            if (!enabled && loading && phase == Phase.Off) {
                CircularProgressIndicator(Modifier.size(36.dp), color = onAccent, strokeWidth = 3.dp)
            } else {
                Icon(
                    Icons.Rounded.PowerSettingsNew,
                    contentDescription = if (phase == Phase.On) "Disconnect" else "Connect",
                    modifier = Modifier.size(56.dp),
                )
            }
        }
    }
}

@Composable
private fun Stat(modifier: Modifier, label: String, value: String, icon: ImageVector) {
    OutlinedCard(modifier) {
        ListItem(
            headlineContent = { Text(value, style = MaterialTheme.typography.titleMedium) },
            overlineContent = { Text(label) },
            leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun ServerCard(model: AppModel, state: VpnState, openLocations: () -> Unit) {
    // While a tunnel is up (or coming up), show the server it's actually using.
    val live = when (state) {
        is VpnState.Connected -> state.server
        is VpnState.Connecting -> state.server
        is VpnState.Blocked -> state.server
        else -> null
    }
    val s = live ?: model.selected
    OutlinedCard(onClick = openLocations, modifier = Modifier.fillMaxWidth()) {
        ListItem(
            overlineContent = {
                Text(
                    when {
                        live != null && state is VpnState.Connected -> "Connected to"
                        live != null -> "Connecting to"
                        model.isAutoPick -> "Fastest server"
                        else -> "Selected server"
                    },
                )
            },
            headlineContent = {
                Text(
                    when {
                        s != null -> s.country
                        model.loading -> "Finding servers…"
                        else -> model.loadError ?: "No server"
                    },
                )
            },
            // "Protected" doesn't cover every app while split tunneling is on, so say so here.
            supportingContent = if (model.splitTunnel.isActive) {
                { Text(splitSummary(model.splitTunnel)) }
            } else null,
            leadingContent = { if (s != null) Flag(s.countryCode) },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (s != null) LatencyBadge(model.latencyOf(s))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun DnsCard(model: AppModel, openDns: () -> Unit) {
    val d = model.dnsInUse
    OutlinedCard(onClick = openDns, modifier = Modifier.fillMaxWidth()) {
        ListItem(
            overlineContent = {
                Text(
                    when {
                        model.protection != Protection.Off -> "DNS · protection on"
                        model.dnsSelection == DnsChoice.AUTO -> "DNS · fastest"
                        else -> "DNS"
                    },
                )
            },
            headlineContent = { Text("${d.name}  ${d.primary.orEmpty()}", maxLines = 1) },
            leadingContent = { Icon(Icons.Rounded.Dns, null, tint = MaterialTheme.colorScheme.primary) },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LatencyBadge(model.dnsLatencyOf(d))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun LockdownHint(openSettings: (() -> Unit)?) {
    OutlinedCard(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        ListItem(
            headlineContent = { Text("No internet with DNS only") },
            supportingContent = { Text("Android's \"Block connections without VPN\" is on. Turn it off, or use Full VPN.") },
            leadingContent = { Icon(Icons.Rounded.WifiOff, null, tint = MaterialTheme.colorScheme.error) },
            trailingContent = openSettings?.let { open -> { TextButton(onClick = open) { Text("Settings") } } },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun NoTrafficHint(onUseFastest: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        ListItem(
            headlineContent = { Text("This server isn't passing traffic") },
            supportingContent = { Text("It connected, but nothing gets through it.") },
            leadingContent = { Icon(Icons.Rounded.WarningAmber, null, tint = LocalStatusColors.current.warning) },
            trailingContent = { TextButton(onClick = onUseFastest) { Text("Use fastest") } },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun SlowHint(onSwitch: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        ListItem(
            headlineContent = { Text("Servers are far away. DNS only is faster.") },
            leadingContent = { Icon(Icons.Rounded.Speed, null, tint = LocalStatusColors.current.warning) },
            trailingContent = { TextButton(onClick = onSwitch) { Text("Switch") } },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}
