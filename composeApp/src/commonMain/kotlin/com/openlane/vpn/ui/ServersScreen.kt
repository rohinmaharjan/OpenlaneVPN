package com.openlane.vpn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openlane.vpn.AppModel
import com.openlane.vpn.model.Server

private enum class Filter(val label: String) { All("All"), Favourites("Favourites") }

@Composable
fun ServersScreen(model: AppModel, done: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(Filter.All) }

    val q = query.trim().lowercase()
    val shown = model.servers
        .filter { filter == Filter.All || it.id in model.favourites }
        .filter { q.isEmpty() || it.country.lowercase().contains(q) || it.countryCode.lowercase() == q || it.host.lowercase().contains(q) }
    val groups = shown.groupBy { it.country }.toList()
        .sortedWith(compareBy<Pair<String, List<Server>>> { -it.second.size }.thenBy { it.first })
        .map { (c, list) -> c to list.sortedBy { model.latencyOf(it) ?: Int.MAX_VALUE } }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Locations", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        if (model.loading) "Updating…" else "${model.servers.size} servers in ${model.servers.map { it.countryCode }.distinct().size} countries",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { model.refresh() }, enabled = !model.loading) {
                    if (model.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, "Refresh servers", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(16.dp))
            SearchField(query) { query = it }
            Spacer(Modifier.height(12.dp))
            Segmented(Filter.entries, filter, { it.label }) { filter = it }
            Spacer(Modifier.height(8.dp))
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (filter == Filter.All && q.isEmpty() && model.servers.isNotEmpty()) {
                item(key = "fastest") {
                    FastestRow(model.isAutoPick, model.fastest?.let { model.latencyOf(it) }) { model.select(null); done() }
                }
            }
            if (groups.isEmpty()) {
                item(key = "empty") { Empty(model, filter, q.isNotEmpty()) }
            }
            for ((country, list) in groups) {
                item(key = "h:$country") {
                    Row(Modifier.padding(top = 14.dp, start = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(country, style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.width(8.dp))
                        Text("${list.size}", style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted)
                    }
                }
                itemsIndexed(list, key = { _, s -> s.id }) { i, s ->
                    ServerRow(
                        s, i + 1, model.latencyOf(s),
                        selected = !model.isAutoPick && model.selected?.id == s.id,
                        favourite = s.id in model.favourites,
                        onFavourite = { model.toggleFavourite(s) },
                    ) { model.select(s); done() }
                }
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().height(48.dp).clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, LocalExtra.current.line, shape).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = LocalExtra.current.muted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text("Search country", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodyLarge)
            BasicTextField(
                value, onChange, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                Icons.Rounded.Close, "Clear", tint = LocalExtra.current.muted,
                modifier = Modifier.size(20.dp).clip(CircleShape).clickable { onChange("") },
            )
        }
    }
}

@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (o in options) {
            val on = o == selected
            Box(
                Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { onSelect(o) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(o), style = MaterialTheme.typography.labelLarge,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RowShell(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .border(1.dp, if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else LocalExtra.current.line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) { content() }
}

@Composable
private fun FastestRow(selected: Boolean, ms: Int?, onClick: () -> Unit) {
    RowShell(selected, onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Brand, BrandDeep))),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Bolt, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Fastest server", style = MaterialTheme.typography.titleMedium)
                Text("Picked by lowest latency", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            LatencyPill(ms)
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Rounded.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun ServerRow(
    s: Server, index: Int, ms: Int?, selected: Boolean, favourite: Boolean,
    onFavourite: () -> Unit, onClick: () -> Unit,
) {
    RowShell(selected, onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Flag(s.countryCode)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("${s.country} #$index", style = MaterialTheme.typography.titleMedium)
                val speed = if (s.speedMbps >= 1) "${s.speedMbps.toInt()} Mbps" else "<1 Mbps"
                Text(
                    "$speed · ${s.sessions} online",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            LatencyPill(ms)
            IconButton(onClick = onFavourite, modifier = Modifier.size(40.dp)) {
                Icon(
                    if (favourite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    if (favourite) "Remove from favourites" else "Add to favourites",
                    tint = if (favourite) LocalExtra.current.warning else LocalExtra.current.muted,
                )
            }
        }
    }
}

@Composable
private fun Empty(model: AppModel, filter: Filter, searching: Boolean) {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            model.loading && model.servers.isEmpty() -> {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Spacer(Modifier.height(12.dp))
                Text("Finding servers…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            model.loadError != null && model.servers.isEmpty() -> {
                Text(model.loadError!!, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                TextButton(onClick = { model.refresh() }) { Text("Try again") }
            }
            searching -> Text("No country matches your search.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            filter == Filter.Favourites -> {
                Icon(Icons.Rounded.StarOutline, null, tint = LocalExtra.current.muted, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(8.dp))
                Text("Tap the star on a server to keep it here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> Text("No servers yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
