package com.quietroute.vpn.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.quietroute.vpn.AppModel
import com.quietroute.vpn.model.SplitMode
import com.quietroute.vpn.model.SplitTunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class InstalledApp(val packageName: String, val label: String)

fun splitSummary(split: SplitTunnel): String {
    val n = split.apps.size
    return when {
        !split.isActive -> "All apps use the VPN"
        split.mode == SplitMode.Exclude -> if (n == 1) "1 app skips the VPN" else "$n apps skip the VPN"
        else -> if (n == 1) "Only 1 app uses the VPN" else "Only $n apps use the VPN"
    }
}

private fun modeHelp(mode: SplitMode) = when (mode) {
    SplitMode.Off -> "Every app uses Full VPN."
    SplitMode.Exclude -> "Ticked apps use your normal connection and stay online if the VPN drops. Their traffic is not protected."
    SplitMode.Only -> "Only ticked apps use Full VPN. Until you tick one, every app uses it. All other traffic is not protected."
}

private fun launcherApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != context.packageName }
        .map { InstalledApp(it.packageName, pm.getApplicationLabel(it).toString()) }
        .sortedBy { it.label.lowercase() }
}

/** Changes apply when the sheet closes, so ticking several apps reconnects the VPN only once. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitTunnelSheet(model: AppModel, dismiss: () -> Unit) {
    val context = LocalContext.current
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var mode by rememberSaveable { mutableStateOf(model.splitTunnel.mode) }
    var chosen by rememberSaveable { mutableStateOf(model.splitTunnel.apps.toList()) }
    var query by rememberSaveable { mutableStateOf("") }
    val chosenSet = remember(chosen) { chosen.toSet() }

    // Apps already ticked when the sheet opened stay at the top while the user ticks others.
    val apps by produceState<List<InstalledApp>?>(null) {
        val first = model.splitTunnel.apps
        value = withContext(Dispatchers.IO) { launcherApps(context) }.sortedByDescending { it.packageName in first }
    }
    val finish = {
        // Drop ticks left behind by apps that are gone, once the list is known.
        val known = apps?.map { it.packageName }?.toSet()
        val kept = if (known == null) chosenSet else chosenSet.filterTo(mutableSetOf()) { it in known }
        model.updateSplitTunnel(SplitTunnel(mode, kept))
        dismiss()
    }

    ModalBottomSheet(onDismissRequest = finish, sheetState = sheet) {
        Column(if (mode == SplitMode.Off) Modifier.navigationBarsPadding() else Modifier.fillMaxHeight()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Split tunneling", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { scope.launch { sheet.hide() }.invokeOnCompletion { finish() } }) { Text("Done") }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                SplitMode.entries.forEachIndexed { i, m ->
                    SegmentedButton(
                        selected = m == mode,
                        onClick = { mode = m },
                        shape = SegmentedButtonDefaults.itemShape(i, SplitMode.entries.size),
                    ) { Text(m.label, maxLines = 1) }
                }
            }
            Text(
                modeHelp(mode),
                Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Applies to Full VPN, not DNS only.",
                Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (mode != SplitMode.Off) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search apps") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear") }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                val list = apps
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (list == null) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    } else {
                        val q = query.trim()
                        val shown = remember(list, q) { list.filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) } }
                        LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
                            items(shown, key = { it.packageName }) { app ->
                                val on = app.packageName in chosenSet
                                ListItem(
                                    headlineContent = { Text(app.label, maxLines = 1) },
                                    leadingContent = { AppIcon(app.packageName) },
                                    trailingContent = { Checkbox(checked = on, onCheckedChange = null) },
                                    modifier = Modifier.toggleable(on, role = Role.Checkbox) { tick ->
                                        chosen = (if (tick) chosenSet + app.packageName else chosenSet - app.packageName).toList()
                                    },
                                )
                            }
                            if (shown.isEmpty()) item(key = "empty") {
                                Text(
                                    "No apps match your search.",
                                    Modifier.fillMaxWidth().padding(24.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            item(key = "navigationBar") { NavigationBarSpacer() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    val bitmap = icon
    if (bitmap != null) {
        Image(bitmap, null, Modifier.size(40.dp))
    } else {
        Icon(Icons.Rounded.Android, null, Modifier.size(40.dp).padding(8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
