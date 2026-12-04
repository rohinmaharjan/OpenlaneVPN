package com.quietroute.vpn.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.quietroute.vpn.AppModel
import com.quietroute.vpn.model.ConnectMode
import com.quietroute.vpn.model.ConnectionProfile
import com.quietroute.vpn.model.MAX_BLOCKED_DOMAINS
import com.quietroute.vpn.model.Protection
import com.quietroute.vpn.vpn.currentWifiName
import com.quietroute.vpn.vpn.hasWifiNamePermission

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeatureSheet(title: String, dismiss: () -> Unit, content: LazyListScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
        LazyColumn(Modifier.fillMaxWidth()) {
            content()
            item(key = "navigationBar") { NavigationBarSpacer() }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Heading(text: String) {
    HorizontalDivider(Modifier.padding(top = 12.dp))
    Text(
        text,
        Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** A text field whose button adds what was typed. [onAdd] returns an error message, or null when it worked. */
@Composable
private fun AddField(label: String, button: String, onAdd: (String) -> String?) {
    var text by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val add = {
        error = onAdd(text)
        if (error == null) { text = ""; focus.clearFocus() }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; error = null },
        label = { Text(label) },
        trailingIcon = { TextButton(onClick = add, enabled = text.isNotBlank()) { Text(button) } },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) add() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun RemovableRow(title: String, removeLabel: String, onRemove: () -> Unit) {
    ListItem(
        headlineContent = { Text(title, maxLines = 1) },
        trailingContent = { IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, removeLabel) } },
    )
}

fun protectionSummary(model: AppModel): String {
    val n = model.blockedDomains.size
    return model.protection.label + if (n == 0) "" else if (n == 1) " · 1 blocked domain" else " · $n blocked domains"
}

@Composable
fun ProtectionSheet(model: AppModel, dismiss: () -> Unit) {
    FeatureSheet("Protection", dismiss) {
        items(Protection.entries, key = { it.name }) { p ->
            val selected = p == model.protection
            ListItem(
                headlineContent = { Text(p.label) },
                supportingContent = { Text(p.dns?.let { d -> "${p.detail} · ${d.name}" } ?: p.detail) },
                leadingContent = { RadioButton(selected = selected, onClick = null) },
                modifier = Modifier.selectable(selected, role = Role.RadioButton) { model.updateProtection(p) },
            )
        }
        item(key = "levelNote") {
            Note("Works in Full VPN and DNS only. An app or browser using its own secure DNS can get around it.")
        }
        item(key = "ownHeading") { Heading("Your blocked domains") }
        item(key = "ownNote") {
            Note(
                if (model.mode == ConnectMode.DnsOnly) "Blocks each domain and everything under it."
                else "These work in DNS only. Switch to it on the Connect screen to use them.",
            )
        }
        item(key = "ownField") {
            AddField("Domain, e.g. example.com", "Block") { text ->
                when {
                    model.addBlockedDomain(text) -> null
                    model.blockedDomains.size >= MAX_BLOCKED_DOMAINS -> "You can block up to $MAX_BLOCKED_DOMAINS domains"
                    else -> "Enter a domain like example.com"
                }
            }
        }
        items(model.blockedDomains.sorted(), key = { "domain:$it" }) { domain ->
            RemovableRow(domain, "Remove $domain") { model.removeBlockedDomain(domain) }
        }
    }
}

fun autoRulesSummary(model: AppModel): String {
    val r = model.autoRules
    return when {
        r.onWifi && r.onMobile -> "On Wi-Fi and mobile data"
        r.onWifi -> "On Wi-Fi"
        r.onMobile -> "On mobile data"
        else -> "Off"
    }
}

@Composable
private fun RuleSwitch(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        trailingContent = { Switch(checked = value, onCheckedChange = null) },
        modifier = Modifier.toggleable(value, role = Role.Switch, onValueChange = onChange),
    )
}

@Composable
fun AutoConnectSheet(model: AppModel, dismiss: () -> Unit) {
    val context = LocalContext.current
    val rules = model.autoRules
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    val addCurrent = {
        val name = currentWifiName(context)
        if (name == null) {
            message = "Couldn't read the Wi-Fi name. Connect to Wi-Fi and turn on location."
        } else {
            message = null
            model.updateAutoRules(model.autoRules.copy(trustedWifi = model.autoRules.trustedWifi + name))
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) addCurrent() else message = "Android only shares the Wi-Fi name with apps that have location access."
    }
    FeatureSheet("Auto-connect rules", dismiss) {
        item(key = "wifi") { RuleSwitch("Connect on Wi-Fi", rules.onWifi) { model.updateAutoRules(rules.copy(onWifi = it)) } }
        item(key = "mobile") { RuleSwitch("Connect on mobile data", rules.onMobile) { model.updateAutoRules(rules.copy(onMobile = it)) } }
        item(key = "note") {
            Note("Android checks these while Quietroute is open. To stay connected all the time, use Always-on VPN in Settings.")
        }
        item(key = "trustedHeading") { Heading("Trusted Wi-Fi") }
        item(key = "trustedNote") {
            Note(
                if (model.killSwitch) "Not used while the kill switch is on, because it keeps the VPN on everywhere."
                else "Rules don't connect on these networks, and a connection started by a rule turns off. You can still connect yourself.",
            )
        }
        item(key = "addCurrent") {
            TextButton(
                onClick = { if (hasWifiNamePermission(context)) addCurrent() else permission.launch(Manifest.permission.ACCESS_FINE_LOCATION) },
                modifier = Modifier.padding(horizontal = 12.dp),
            ) { Text("Add current Wi-Fi") }
        }
        message?.let { text -> item(key = "message") { Note(text) } }
        items(rules.trustedWifi.sorted(), key = { "ssid:$it" }) { name ->
            RemovableRow(name, "Remove $name") { model.updateAutoRules(rules.copy(trustedWifi = rules.trustedWifi - name)) }
        }
    }
}

private fun profileDetail(model: AppModel, p: ConnectionProfile): String {
    val place = if (p.mode == ConnectMode.DnsOnly) "DNS only" else model.servers.firstOrNull { it.id == p.serverId }?.country ?: "Fastest server"
    return if (p.protection == Protection.Off) place else "$place · ${p.protection.label}"
}

@Composable
fun ProfilesSheet(model: AppModel, dismiss: () -> Unit) {
    FeatureSheet("Profiles", dismiss) {
        item(key = "note") { Note("A profile saves your mode, server, protocol, DNS and protection. Tap one to switch to it.") }
        item(key = "field") {
            AddField("Name, e.g. Travel", "Save") { if (model.saveProfile(it)) null else "Enter a name" }
        }
        items(model.profiles, key = { it.id }) { p ->
            val active = p.id == model.activeProfile?.id
            ListItem(
                headlineContent = { Text(p.name, maxLines = 1) },
                supportingContent = { Text(profileDetail(model, p), maxLines = 1) },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (active) Icon(Icons.Rounded.Check, "In use", tint = MaterialTheme.colorScheme.primary)
                        IconButton(onClick = { model.deleteProfile(p) }) { Icon(Icons.Rounded.Close, "Delete ${p.name}") }
                    }
                },
                modifier = Modifier.selectable(active, role = Role.Button) { model.applyProfile(p) },
            )
        }
    }
}
