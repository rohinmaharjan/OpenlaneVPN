package com.quietroute.vpn.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.quietroute.vpn.AppModel
import com.quietroute.vpn.SpeedResult
import com.quietroute.vpn.model.ConnectMode
import com.quietroute.vpn.speed.SpeedPhase
import com.quietroute.vpn.speed.SpeedState
import com.quietroute.vpn.speed.Verdict
import com.quietroute.vpn.speed.verdictFor
import com.quietroute.vpn.vpn.VpnState
import kotlin.math.log10

private const val GAUGE_MAX = 500.0

/** Log scale so 5 Mbps and 300 Mbps both move the needle visibly. */
private fun gaugeFraction(mbps: Double): Float = (log10(1 + mbps) / log10(1 + GAUGE_MAX)).toFloat().coerceIn(0f, 1f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedScreen(model: AppModel, openLocations: () -> Unit) {
    val s by model.speedTest.state.collectAsStateWithLifecycle()
    val vpn by model.engine.state.collectAsStateWithLifecycle()
    val connected = vpn is VpnState.Connected
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0),
        topBar = { LargeTopAppBar(title = { Text("Speed test") }, scrollBehavior = scroll) },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Note(
                    Icons.Rounded.Info,
                    if (connected) "Testing: ${model.speedContext}"
                    else "Testing: without VPN. Connect first to test the VPN's speed.",
                )
                Spacer(Modifier.height(16.dp))
                Gauge(s)
                Button(
                    onClick = { if (s.running) model.speedTest.stop() else model.runSpeedTest() },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) {
                    Text(
                        when {
                            s.running -> "Stop"
                            s.phase == SpeedPhase.Done || s.phase == SpeedPhase.Failed -> "Test again"
                            else -> "Start test"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Metric(Modifier.weight(1f), "Ping", s.pingMs?.toString() ?: "—", "ms", Icons.Rounded.NetworkPing,
                        active = s.phase == SpeedPhase.Ping, sub = s.jitterMs?.let { "jitter $it ms" })
                    Metric(Modifier.weight(1f), "Download", formatMbps(s.downMbps ?: s.liveMbps.takeIf { s.phase == SpeedPhase.Download }), "Mbps",
                        Icons.Rounded.ArrowDownward, active = s.phase == SpeedPhase.Download)
                    Metric(Modifier.weight(1f), "Upload", formatMbps(s.upMbps ?: s.liveMbps.takeIf { s.phase == SpeedPhase.Upload }), "Mbps",
                        Icons.Rounded.ArrowUpward, active = s.phase == SpeedPhase.Upload)
                }

                s.error?.let {
                    Spacer(Modifier.height(12.dp))
                    Note(Icons.Rounded.Warning, it, MaterialTheme.colorScheme.error)
                }

                if (s.phase == SpeedPhase.Done) verdictFor(s)?.let { v ->
                    Spacer(Modifier.height(12.dp))
                    VerdictCard(
                        v, s,
                        showActions = model.mode == ConnectMode.Vpn && (v == Verdict.Okay || v == Verdict.Slow),
                        onServers = openLocations,
                        onDnsOnly = { model.updateMode(ConnectMode.DnsOnly) },
                    )
                }

                if (model.speedHistory.isNotEmpty()) {
                    Spacer(Modifier.height(24.dp))
                    Text(
                        "Recent tests", Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    )
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        model.speedHistory.forEachIndexed { i, r ->
                            if (i > 0) HorizontalDivider()
                            HistoryItem(r)
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                NavigationBarSpacer()
            }
        }
    }
}

@Composable
private fun Note(icon: ImageVector, text: String, tint: Color = MaterialTheme.colorScheme.primary) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        ListItem(
            headlineContent = { Text(text, style = MaterialTheme.typography.bodyMedium) },
            leadingContent = { Icon(icon, null, tint = tint) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun Gauge(s: SpeedState) {
    val target = if (s.phase == SpeedPhase.Idle || s.phase == SpeedPhase.Ping || s.phase == SpeedPhase.Failed) 0f else gaugeFraction(s.liveMbps)
    val frac by animateFloatAsState(target, tween(350), label = "gauge")
    val colors = if (s.phase == SpeedPhase.Upload) {
        listOf(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.primary)
    } else {
        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
    }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val sweep = 240f
    Box(Modifier.size(260.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(240.dp)) {
            val w = 16.dp.toPx()
            val inset = Offset(w / 2, w / 2)
            val arc = Size(size.width - w, size.height - w)
            drawArc(track, 150f, sweep, false, inset, arc, style = Stroke(w, cap = StrokeCap.Round))
            if (frac > 0.002f) {
                drawArc(Brush.sweepGradient(colors + colors.first()), 150f, sweep * frac, false, inset, arc, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                when (s.phase) {
                    SpeedPhase.Idle, SpeedPhase.Failed -> "—"
                    SpeedPhase.Ping -> s.pingMs?.toString() ?: "…"
                    else -> formatMbps(s.liveMbps)
                },
                style = MaterialTheme.typography.displayLarge,
            )
            Text(if (s.phase == SpeedPhase.Ping) "ms" else "Mbps", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        Row(Modifier.align(Alignment.BottomCenter).size(width = 200.dp, height = 56.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("500+", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Metric(modifier: Modifier, label: String, value: String, unit: String, icon: ImageVector, active: Boolean, sub: String? = null) {
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(12.dp)) {
            // The three tiles share a narrow row (about 100 dp each on a 360 dp phone), so the label and
            // value shrink to fit instead of being cut off ("Downloa").
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                FittedText(label, MaterialTheme.typography.labelMedium, minSize = 9.sp)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                FittedText(value, MaterialTheme.typography.titleLarge, minSize = 14.sp, modifier = Modifier.weight(1f, fill = false))
                Text(unit, Modifier.padding(bottom = 3.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
            }
            Text(sub ?: " ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (active) ElevatedCard(modifier) { content() } else OutlinedCard(modifier) { content() }
}

/** One line of text that steps its size down (to [minSize]) until it fits. */
@Composable
private fun FittedText(text: String, style: TextStyle, minSize: TextUnit, modifier: Modifier = Modifier) {
    BasicText(
        text, modifier,
        style = style.copy(color = LocalContentColor.current),
        maxLines = 1, softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = minSize, maxFontSize = style.fontSize),
    )
}

@Composable
private fun VerdictCard(v: Verdict, s: SpeedState, showActions: Boolean, onServers: () -> Unit, onDnsOnly: () -> Unit) {
    val good = v == Verdict.Great || v == Verdict.Good
    val c = when (v) {
        Verdict.Great, Verdict.Good -> LocalStatusColors.current.protected
        Verdict.Okay -> LocalStatusColors.current.warning
        Verdict.Slow -> MaterialTheme.colorScheme.error
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        ListItem(
            headlineContent = { Text(v.title) },
            supportingContent = { Text("${v.detail} Used ${formatBytes(s.bytesUsed)} of data.") },
            leadingContent = { Icon(if (good) Icons.Rounded.CheckCircle else Icons.Rounded.Speed, null, tint = c) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        if (showActions) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onServers, modifier = Modifier.weight(1f)) { Text("Other server", maxLines = 1) }
                FilledTonalButton(onClick = onDnsOnly, modifier = Modifier.weight(1f)) { Text("Use DNS only", maxLines = 1) }
            }
        }
    }
}

@Composable
private fun HistoryItem(r: SpeedResult) {
    ListItem(
        headlineContent = { Text(r.context, maxLines = 1) },
        supportingContent = { Text("↓ ${formatMbps(r.downMbps)}  ↑ ${formatMbps(r.upMbps)} Mbps  ·  ${r.pingMs} ms") },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
