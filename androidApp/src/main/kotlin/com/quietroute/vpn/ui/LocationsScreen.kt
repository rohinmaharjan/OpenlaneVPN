package com.quietroute.vpn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DockedSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quietroute.vpn.AppModel
import com.quietroute.vpn.model.Server
import com.quietroute.vpn.model.VpnProtocol

private enum class Filter(val label: String) { All("All"), Favourites("Favourites") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationsScreen(model: AppModel, done: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.All) }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val q = query.trim().lowercase()
    val servers = remember(model.servers, model.protocol) { model.usableServers }
    val favourites = model.favourites
    val groups = remember(servers, favourites, filter, q, model.measured.toMap()) {
        servers
            .filter { filter == Filter.All || it.id in favourites }
            .filter { q.isEmpty() || it.country.lowercase().contains(q) || it.countryCode.lowercase() == q || it.host.lowercase().contains(q) }
            .groupBy { it.country }.toList()
            .sortedWith(compareBy<Pair<String, List<Server>>> { -it.second.size }.thenBy { it.first })
            .map { (c, list) -> c to list.sortedBy { model.latencyOf(it) ?: Int.MAX_VALUE } }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            LargeTopAppBar(
                title = { Text("Locations") },
                actions = {
                    IconButton(onClick = { model.refresh() }, enabled = !model.loading) {
                        Icon(Icons.Rounded.Refresh, "Refresh servers")
                    }
                },
                scrollBehavior = scroll,
            )
        },
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = model.loading,
            onRefresh = { model.refresh() },
            modifier = Modifier.fillMaxSize().padding(pad),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "search") {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        DockedSearchBar(
                            inputField = {
                                SearchBarDefaults.InputField(
                                    query = query,
                                    onQueryChange = { query = it },
                                    onSearch = {},
                                    expanded = false,
                                    onExpandedChange = {},
                                    placeholder = { Text("Search country") },
                                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                                    trailingIcon = {
                                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear") }
                                    },
                                )
                            },
                            expanded = false,
                            onExpandedChange = {},
                            modifier = Modifier.fillMaxWidth(),
                        ) {}
                        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            for (f in Filter.entries) {
                                FilterChip(selected = f == filter, onClick = { filter = f }, label = { Text(f.label) })
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (model.loading) "Updating…" else "${servers.size} servers · ${servers.map { it.countryCode }.distinct().size} countries",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (filter == Filter.All && q.isEmpty() && servers.isNotEmpty()) {
                    item(key = "fastest") {
                        val fastest = model.fastest
                        ServerItem(
                            headline = "Fastest server",
                            supporting = "Picked by lowest latency",
                            leading = {
                                Icon(
                                    Icons.Rounded.Bolt, null,
                                    Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, androidx.compose.foundation.shape.CircleShape).padding(8.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            },
                            ms = fastest?.let(model::latencyOf),
                            selected = model.isAutoPick,
                        ) { model.select(null); done() }
                    }
                }
                if (groups.isEmpty()) item(key = "empty") { Empty(model, filter, q.isNotEmpty()) }
                for ((country, list) in groups) {
                    stickyHeader(key = "h:$country") {
                        Text(
                            "$country · ${list.size}",
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    itemsIndexed(list, key = { _, s -> s.id }) { i, s ->
                        val speed = if (s.speedMbps >= 1) "${s.speedMbps.toInt()} Mbps" else "<1 Mbps"
                        ServerItem(
                            headline = "${s.country} #${i + 1}",
                            supporting = "$speed · ${s.sessions} online",
                            leading = { Flag(s.countryCode) },
                            ms = model.latencyOf(s),
                            selected = !model.isAutoPick && model.selected?.id == s.id,
                            favourite = s.id in favourites,
                            onFavourite = { model.toggleFavourite(s) },
                        ) { model.select(s); done() }
                    }
                }
                item(key = "navigationBar") { NavigationBarSpacer() }
            }
        }
    }
}

@Composable
private fun ServerItem(
    headline: String,
    supporting: String,
    leading: @Composable () -> Unit,
    ms: Int?,
    selected: Boolean,
    favourite: Boolean? = null,
    onFavourite: () -> Unit = {},
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(headline) },
        supportingContent = { Text(supporting, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingContent = leading,
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LatencyBadge(ms)
                when {
                    favourite != null -> IconToggleButton(checked = favourite, onCheckedChange = { onFavourite() }) {
                        Icon(
                            if (favourite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                            if (favourite) "Remove from favourites" else "Add to favourites",
                            tint = if (favourite) LocalStatusColors.current.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    selected -> Icon(Icons.Rounded.CheckCircle, "Selected", Modifier.padding(12.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        ),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun Empty(model: AppModel, filter: Filter, searching: Boolean) {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        when {
            model.loading && model.servers.isEmpty() -> {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("Finding servers…", color = muted)
            }
            model.loadError != null && model.servers.isEmpty() -> {
                Text(model.loadError!!, color = muted, textAlign = TextAlign.Center)
                TextButton(onClick = { model.refresh() }) { Text("Try again") }
            }
            model.servers.isNotEmpty() && model.usableServers.isEmpty() -> {
                Text("No servers offer ${model.protocol.label} right now.", color = muted, textAlign = TextAlign.Center)
                TextButton(onClick = { model.updateProtocol(VpnProtocol.Auto) }) { Text("Use Automatic") }
            }
            searching -> Text("No country matches your search.", color = muted)
            filter == Filter.Favourites -> {
                Icon(Icons.Rounded.StarOutline, null, tint = muted, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(8.dp))
                Text("Tap the star on a server to keep it here.", color = muted, textAlign = TextAlign.Center)
            }
            else -> Text("No servers yet.", color = muted)
        }
    }
}
