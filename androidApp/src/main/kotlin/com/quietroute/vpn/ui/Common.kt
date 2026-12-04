package com.quietroute.vpn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quietroute.vpn.model.Quality
import com.quietroute.vpn.model.flagEmoji
import com.quietroute.vpn.model.latencyQuality
import kotlin.math.round

/**
 * Ends a scrolling screen so its last row can clear the system navigation buttons. It takes no
 * height where something else already covers them, such as the bottom bar on phones.
 */
@Composable
fun NavigationBarSpacer() {
    Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
}

/** A country's flag in a round tile. */
@Composable
fun Flag(countryCode: String, size: Dp = 40.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) { Text(flagEmoji(countryCode), fontSize = (size.value * 0.55f).sp) }
}

@Composable
fun qualityColor(q: Quality): Color = when (q) {
    Quality.Great -> LocalStatusColors.current.protected
    Quality.Good -> LocalStatusColors.current.warning
    Quality.Slow -> MaterialTheme.colorScheme.error
    Quality.Unknown -> MaterialTheme.colorScheme.outline
}

/** Measured latency as a coloured badge: green fast, amber fine, red slow, grey not measured. */
@Composable
fun LatencyBadge(ms: Int?) {
    val c = qualityColor(latencyQuality(ms))
    Badge(containerColor = c.copy(alpha = 0.16f), contentColor = c) {
        Text(if (ms == null) "—" else "$ms ms", style = MaterialTheme.typography.labelMedium)
    }
}

fun formatMbps(v: Double?): String = when {
    v == null -> "—"
    v < 10 -> oneDecimal(v)
    else -> v.toInt().toString()
}

fun formatBytes(b: Long): String = when {
    b < 1_000 -> "$b B"
    b < 1_000_000 -> "${oneDecimal(b / 1_000.0)} KB"
    b < 1_000_000_000 -> "${oneDecimal(b / 1_000_000.0)} MB"
    else -> "${oneDecimal(b / 1_000_000_000.0)} GB"
}

fun oneDecimal(v: Double): String {
    val r = round(v * 10).toLong()
    return "${r / 10}.${r % 10}"
}

fun formatDuration(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    fun two(n: Long) = n.toString().padStart(2, '0')
    return "${two(h)}:${two(m)}:${two(s)}"
}
