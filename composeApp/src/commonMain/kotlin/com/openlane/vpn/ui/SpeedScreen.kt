package com.openlane.vpn.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NetworkPing
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openlane.vpn.AppModel
import com.openlane.vpn.SpeedResult
import com.openlane.vpn.model.ConnectMode
import com.openlane.vpn.speed.SpeedPhase
import com.openlane.vpn.speed.SpeedState
import com.openlane.vpn.speed.Verdict
import com.openlane.vpn.speed.verdictFor
import com.openlane.vpn.vpn.VpnState
import kotlin.math.log10

private const val GAUGE_MAX = 500.0

fun formatMbps(v: Double?): String = when {
    v == null -> "—"
    v < 10 -> oneDecimal(v)
    else -> v.toInt().toString()
}

/** Log scale so 5 Mbps and 300 Mbps both move the needle visibly. */
private fun gaugeFraction(mbps: Double): Float = (log10(1 + mbps) / log10(1 + GAUGE_MAX)).toFloat().coerceIn(0f, 1f)

@Composable
fun SpeedScreen(model: AppModel, openServers: () -> Unit) {
    val s by model.speedTest.state.collectAsState()
    val vpn by model.engine.state.collectAsState()
    val connected = vpn is VpnState.Connected

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth()) {
            Text("Speed test", style = MaterialTheme.typography.headlineSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (connected) LocalExtra.current.protected else LocalExtra.current.muted))
                Spacer(Modifier.width(8.dp))
                Text("Testing: ${model.speedContext}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (connected && model.demoNow) {
            Spacer(Modifier.height(10.dp))
            Note(Icons.Rounded.Info, "Demo mode: traffic isn't tunnelled yet, so this measures your own connection.")
        } else if (!connected) {
            Spacer(Modifier.height(10.dp))
            Note(Icons.Rounded.Info, "Connect first to test the VPN's speed. Testing now measures your normal connection.")
        }

        Spacer(Modifier.height(20.dp))
        Gauge(s)
        Spacer(Modifier.height(8.dp))

        Button(
            onClick = { if (s.running) model.speedTest.stop() else model.runSpeedTest() },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (s.running) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary,
                contentColor = if (s.running) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Text(
                when { s.running -> "Stop"; s.phase == SpeedPhase.Done || s.phase == SpeedPhase.Failed -> "Test again"; else -> "Start test" },
                style = MaterialTheme.typography.titleMedium,
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Metric(Modifier.weight(1f), "Ping", s.pingMs?.let { "$it" } ?: "—", "ms", Icons.Rounded.NetworkPing,
                active = s.phase == SpeedPhase.Ping, sub = s.jitterMs?.let { "jitter $it ms" })
            Metric(Modifier.weight(1f), "Download", formatMbps(s.downMbps ?: s.liveMbps.takeIf { s.phase == SpeedPhase.Download }), "Mbps",
                Icons.Rounded.ArrowDownward, active = s.phase == SpeedPhase.Download)
            Metric(Modifier.weight(1f), "Upload", formatMbps(s.upMbps ?: s.liveMbps.takeIf { s.phase == SpeedPhase.Upload }), "Mbps",
                Icons.Rounded.ArrowUpward, active = s.phase == SpeedPhase.Upload)
        }

        s.error?.let {
            Spacer(Modifier.height(12.dp))
            Note(Icons.Rounded.Warning, it, LocalExtra.current.danger)
        }

        if (s.phase == SpeedPhase.Done) {
            verdictFor(s)?.let { v ->
                Spacer(Modifier.height(12.dp))
                VerdictCard(v, s, showActions = model.mode == ConnectMode.Vpn && (v == Verdict.Okay || v == Verdict.Slow),
                    onServers = openServers, onDnsOnly = { model.updateMode(ConnectMode.DnsOnly) })
            }
        }

        if (model.speedHistory.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            SectionLabel("Recent tests", Modifier.fillMaxWidth())
            Panel(padding = 0.dp) {
                model.speedHistory.forEachIndexed { i, r ->
                    if (i > 0) androidx.compose.material3.HorizontalDivider(color = LocalExtra.current.line)
                    HistoryRow(r)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Note(icon: ImageVector, text: String, tint: Color = MaterialTheme.colorScheme.primary) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.10f)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Gauge(s: SpeedState) {
    val x = LocalExtra.current
    val target = if (s.phase == SpeedPhase.Idle || s.phase == SpeedPhase.Ping || s.phase == SpeedPhase.Failed) 0f else gaugeFraction(s.liveMbps)
    val frac by animateFloatAsState(target, tween(350), label = "gauge")
    val upload = s.phase == SpeedPhase.Upload
    val colors = if (upload) listOf(Brand, Color(0xFF9B8CFF)) else listOf(Mint, Color(0xFF4FD8F0))
    val track = x.ringIdle
    val sweep = 240f
    Box(Modifier.size(260.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(240.dp)) {
            val w = 16.dp.toPx()
            val inset = w / 2
            val arc = Size(size.width - w, size.height - w)
            drawArc(track, 150f, sweep, false, Offset(inset, inset), arc, style = Stroke(w, cap = StrokeCap.Round))
            if (frac > 0.002f) {
                drawArc(Brush.sweepGradient(colors + colors.first()), 150f, sweep * frac, false, Offset(inset, inset), arc, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                when (s.phase) {
                    SpeedPhase.Idle, SpeedPhase.Failed -> "—"
                    SpeedPhase.Ping -> s.pingMs?.toString() ?: "…"
                    else -> formatMbps(s.liveMbps)
                },
                fontSize = 56.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(if (s.phase == SpeedPhase.Ping) "ms" else "Mbps", style = MaterialTheme.typography.titleMedium, color = x.muted)
            Spacer(Modifier.height(6.dp))
            Text(
                when (s.phase) {
                    SpeedPhase.Idle -> "Tap Start test"
                    SpeedPhase.Ping -> "Measuring ping…"
                    SpeedPhase.Download -> "Testing download…"
                    SpeedPhase.Upload -> "Testing upload…"
                    SpeedPhase.Done -> "Download speed"
                    SpeedPhase.Failed -> "Test failed"
                },
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.align(Alignment.BottomCenter).width(200.dp).padding(bottom = 40.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0", style = MaterialTheme.typography.labelSmall, color = x.muted)
            Text("500+", style = MaterialTheme.typography.labelSmall, color = x.muted)
        }
    }
}

@Composable
private fun Metric(modifier: Modifier, label: String, value: String, unit: String, icon: ImageVector, active: Boolean, sub: String? = null) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(if (active) 1.5.dp else 1.dp, if (active) MaterialTheme.colorScheme.primary else LocalExtra.current.line, shape)
            .padding(horizontal = 10.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (active) MaterialTheme.colorScheme.primary else LocalExtra.current.muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(3.dp))
            Text(label, style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp), color = LocalExtra.current.muted, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Clip)
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.width(3.dp))
            Text(unit, style = MaterialTheme.typography.labelSmall, color = LocalExtra.current.muted, modifier = Modifier.padding(bottom = 3.dp))
        }
        Text(sub ?: " ", style = MaterialTheme.typography.labelSmall, color = LocalExtra.current.muted)
    }
}

@Composable
private fun VerdictCard(v: Verdict, s: SpeedState, showActions: Boolean, onServers: () -> Unit, onDnsOnly: () -> Unit) {
    val x = LocalExtra.current
    val c = when (v) { Verdict.Great, Verdict.Good -> x.protected; Verdict.Okay -> x.warning; Verdict.Slow -> x.danger }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(c.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(if (v == Verdict.Great || v == Verdict.Good) Icons.Rounded.CheckCircle else Icons.Rounded.Speed, null, tint = c)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(v.title, style = MaterialTheme.typography.titleMedium)
                Text(v.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Used ${formatBytes(s.bytesUsed)} of data",
            style = MaterialTheme.typography.labelSmall, color = x.muted,
            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End,
        )
        if (showActions) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onServers, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp)) { Text("Other server", maxLines = 1) }
                Button(onClick = onDnsOnly, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp)) { Text("Use DNS only", maxLines = 1) }
            }
        }
    }
}

@Composable
private fun HistoryRow(r: SpeedResult) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(r.context, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1)
        Text(
            "↓ ${formatMbps(r.downMbps)}  ↑ ${formatMbps(r.upMbps)}  ·  ${r.pingMs} ms",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
