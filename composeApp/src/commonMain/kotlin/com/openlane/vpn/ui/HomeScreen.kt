package com.openlane.vpn.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.openlane.vpn.AppModel
import com.openlane.vpn.model.ConnectMode
import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.vpn.VpnState
import kotlinx.coroutines.delay

private enum class Phase { Off, Busy, On, Failed }

@Composable
fun HomeScreen(model: AppModel, openServers: () -> Unit, openDns: () -> Unit) {
    val state by model.engine.state.collectAsState()
    val traffic by model.engine.traffic.collectAsState()
    val x = LocalExtra.current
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
            delay(500)
        } else seconds = 0
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(11.dp))
                    .background(Brush.linearGradient(listOf(Brand, BrandDeep))),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Bolt, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(10.dp))
            Text("Openlane", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            if (model.demoNow) {
                Text(
                    "Demo mode",
                    Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(20.dp))
        Segmented(ConnectMode.entries, model.mode, { it.label }, model::updateMode)
        if (!dnsMode && model.vpnLooksSlow && phase == Phase.Off) {
            Spacer(Modifier.height(10.dp))
            SlowHint { model.updateMode(ConnectMode.DnsOnly) }
            Spacer(Modifier.height(16.dp))
        } else {
            Spacer(Modifier.height(28.dp))
        }
        AnimatedContent(phase to dnsMode, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "status") { (p, dns) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    when (p) { Phase.On -> if (dns) "Secure DNS on" else "Protected"; Phase.Busy -> if (state is VpnState.Disconnecting) "Disconnecting" else "Connecting"; Phase.Failed -> if (state is VpnState.Blocked) "Internet blocked" else "Couldn't connect"; Phase.Off -> "Not protected" },
                    style = MaterialTheme.typography.headlineMedium,
                    color = when (p) { Phase.On -> x.protected; Phase.Failed -> x.danger; else -> MaterialTheme.colorScheme.onBackground },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when (val s = state) {
                is VpnState.Connected -> formatDuration(seconds)
                is VpnState.Connecting -> "${s.step}…"
                is VpnState.Failed -> s.reason
                is VpnState.Blocked -> "VPN dropped. Kill switch is on, reconnecting…"
                VpnState.Disconnecting -> if (dnsMode) "Turning off secure DNS…" else "Closing the tunnel…"
                VpnState.Disconnected -> if (dnsMode) "Encrypts lookups only. Lighter than a full VPN" else "Tap to connect your device"
            },
            style = if (state is VpnState.Connected) Mono else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(28.dp))
        PowerButton(phase, enabled = model.canConnect, loading = model.loading) { model.toggleConnection() }
        Spacer(Modifier.height(28.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (dnsMode) {
                val lookups = traffic.lookups
                Stat(Modifier.weight(1f), "Lookups",
                    if (phase != Phase.On) "—" else lookups?.toString() ?: formatBytes(traffic.downBytes + traffic.upBytes),
                    Icons.Rounded.SwapVert, x.protected)
                if (model.demoNow) Stat(Modifier.weight(1f), "Tunnel", "None", Icons.Rounded.Speed, MaterialTheme.colorScheme.primary)
                else Stat(Modifier.weight(1f), "Encryption", if (model.dnsInUse.id == "custom") "Off" else "On", Icons.Rounded.Speed, MaterialTheme.colorScheme.primary)
            } else {
            Stat(Modifier.weight(1f), "Download", if (phase == Phase.On) formatBytes(traffic.downBytes) else "—", Icons.Rounded.ArrowDownward, x.protected)
            Stat(Modifier.weight(1f), "Upload", if (phase == Phase.On) formatBytes(traffic.upBytes) else "—", Icons.Rounded.ArrowUpward, MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (dnsMode) DnsCard(model, openDns) else ServerCard(model, openServers)

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PowerButton(phase: Phase, enabled: Boolean, loading: Boolean, onClick: () -> Unit) {
    val x = LocalExtra.current
    val accent by animateColorAsState(
        when (phase) { Phase.On -> x.protected; Phase.Failed -> x.danger; else -> MaterialTheme.colorScheme.primary },
        tween(450), label = "accent",
    )
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "angle")
    val pulse by spin.animateFloat(1f, 1.06f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "pulse")
    val fill by animateFloatAsState(if (phase == Phase.On) 1f else 0f, tween(600), label = "fill")
    val ringIdle = x.ringIdle

    Box(Modifier.size(224.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(224.dp).scale(if (phase == Phase.On) pulse else 1f).clip(CircleShape)
                .background(accent.copy(alpha = if (phase == Phase.Off) 0.06f else 0.12f)),
        )
        Canvas(Modifier.size(190.dp)) {
            val w = 7.dp.toPx()
            val inset = w / 2
            val arcSize = Size(size.width - w, size.height - w)
            drawArc(ringIdle, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
            if (phase == Phase.Busy) {
                drawArc(accent, angle - 90f, 95f, false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
            } else if (fill > 0f) {
                drawArc(accent, -90f, 360f * fill, false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
        Box(
            Modifier.size(146.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.78f))))
                .clickable(
                    enabled = enabled || phase != Phase.Off,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = androidx.compose.material3.ripple(color = Color.White),
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (!enabled && loading && phase == Phase.Off) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
            } else {
                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = if (phase == Phase.On) "Disconnect" else "Connect", tint = Color.White, modifier = Modifier.size(56.dp))
            }
        }
    }
}

@Composable
private fun Stat(modifier: Modifier, label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color) {
    Panel(modifier, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(label, style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted)
                Text(value, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun ServerCard(model: AppModel, openServers: () -> Unit) {
    // While a tunnel is up (or coming up), show the server it's actually using.
    val state by model.engine.state.collectAsState()
    val live = when (val st = state) {
        is VpnState.Connected -> st.server
        is VpnState.Connecting -> st.server
        is VpnState.Blocked -> st.server
        else -> null
    }
    val s = live ?: model.selected
    Panel(Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = openServers), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s != null) Flag(s.countryCode, 44.dp) else Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        live != null && state is VpnState.Connected -> "Connected to"
                        live != null -> "Connecting to"
                        model.isAutoPick -> "Fastest server"
                        else -> "Selected server"
                    },
                    style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted,
                )
                Text(
                    when {
                        s != null -> s.country
                        model.loading -> "Finding servers…"
                        else -> model.loadError ?: "No server"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (s != null) LatencyPill(model.latencyOf(s))
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = LocalExtra.current.muted)
        }
    }
}

@Composable
private fun DnsCard(model: AppModel, openDns: () -> Unit) {
    val d = model.dnsInUse
    Panel(Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = openDns), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Dns, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (model.dnsSelection == DnsChoice.AUTO) "DNS · fastest" else "DNS",
                    style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted,
                )
                Text("${d.name}  ${d.primary.orEmpty()}", style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
            LatencyPill(model.dnsLatencyOf(d))
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = LocalExtra.current.muted)
        }
    }
}

@Composable
private fun SlowHint(onClick: () -> Unit) {
    val c = LocalExtra.current.warning
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.copy(alpha = 0.12f))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Speed, null, tint = c, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            "Servers are far away. DNS only is faster.",
            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text("Switch", style = MaterialTheme.typography.labelLarge, color = c)
    }
}
