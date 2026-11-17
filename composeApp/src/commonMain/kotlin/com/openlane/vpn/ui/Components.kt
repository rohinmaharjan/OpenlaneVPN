package com.openlane.vpn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openlane.vpn.model.Quality
import com.openlane.vpn.model.flagEmoji
import com.openlane.vpn.model.latencyQuality

@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, LocalExtra.current.line, shape)
            .padding(padding),
        content = content,
    )
}

@Composable
fun Flag(countryCode: String, size: Dp = 40.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(flagEmoji(countryCode), fontSize = (size.value * 0.55f).sp)
    }
}

@Composable
fun qualityColor(q: Quality): Color {
    val x = LocalExtra.current
    return when (q) {
        Quality.Great -> x.protected
        Quality.Good -> x.warning
        Quality.Slow -> x.danger
        Quality.Unknown -> x.muted
    }
}

@Composable
fun LatencyPill(ms: Int?) {
    val c = qualityColor(latencyQuality(ms))
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(c))
        Text(
            if (ms == null) "—" else "$ms ms",
            style = MaterialTheme.typography.labelMedium,
            color = c,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier.padding(start = 4.dp, bottom = 8.dp, top = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        color = LocalExtra.current.muted,
        letterSpacing = 1.sp,
    )
}

fun formatBytes(b: Long): String = when {
    b < 1_000 -> "$b B"
    b < 1_000_000 -> "${oneDecimal(b / 1_000.0)} KB"
    b < 1_000_000_000 -> "${oneDecimal(b / 1_000_000.0)} MB"
    else -> "${oneDecimal(b / 1_000_000_000.0)} GB"
}

fun oneDecimal(v: Double): String {
    val r = kotlin.math.round(v * 10).toLong()
    return "${r / 10}.${r % 10}"
}

fun formatDuration(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    fun two(n: Long) = n.toString().padStart(2, '0')
    return "${two(h)}:${two(m)}:${two(s)}"
}
