package com.quietroute.vpn.ui

import androidx.activity.compose.LocalActivity
import com.quietroute.vpn.ads.Ads
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.StarRate
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.quietroute.vpn.AppModel
import com.quietroute.vpn.model.DnsChoice
import com.quietroute.vpn.model.Protection
import com.quietroute.vpn.model.ThemeMode
import com.quietroute.vpn.model.VpnProtocol
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(model: AppModel) {
    var showProtocols by rememberSaveable { mutableStateOf(false) }
    var showSplit by rememberSaveable { mutableStateOf(false) }
    var showProtection by rememberSaveable { mutableStateOf(false) }
    var showAutoRules by rememberSaveable { mutableStateOf(false) }
    var showProfiles by rememberSaveable { mutableStateOf(false) }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0),
        topBar = { LargeTopAppBar(title = { Text("Settings") }, scrollBehavior = scroll) },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
            section("Connection")
            item {
                SwitchItem(Icons.Rounded.AutoMode, "Auto-connect", "Connect when the app opens", model.autoConnect, model::updateAutoConnect)
                SwitchItem(Icons.Rounded.Shield, "Kill switch", "Block internet if the VPN drops", model.killSwitch, model::updateKillSwitch)
                model.engine.openSystemVpnSettings?.let { open ->
                    NavItem(Icons.AutoMirrored.Rounded.OpenInNew, "Always-on VPN", "Android VPN settings", onClick = open)
                }
                BackgroundUseItem()
                NavItem(Icons.Rounded.SwapHoriz, "Protocol", model.protocol.label) { showProtocols = true }
                NavItem(Icons.AutoMirrored.Rounded.CallSplit, "Split tunneling", splitSummary(model.splitTunnel)) { showSplit = true }
                NavItem(Icons.Rounded.Wifi, "Auto-connect rules", autoRulesSummary(model)) { showAutoRules = true }
                NavItem(Icons.Rounded.BookmarkBorder, "Profiles", if (model.profiles.isEmpty()) "Save your settings" else model.activeProfile?.name ?: "${model.profiles.size} saved") { showProfiles = true }
                SwitchItem(Icons.Rounded.Lan, "Local network", "Reach printers and casting devices on Full VPN", model.allowLocalNetwork, model::updateAllowLocalNetwork)
            }

            section("Protection")
            item { NavItem(Icons.Rounded.GppGood, "Block threats and ads", protectionSummary(model)) { showProtection = true } }

            section("DNS")
            for (d in model.dnsChoices) {
                item(key = "dns:${d.id}") {
                    val selected = d.id == model.dnsSelection.id
                    val enabled = model.protection == Protection.Off
                    ListItem(
                        headlineContent = { Text(d.name) },
                        supportingContent = {
                            Text(
                                when {
                                    d == DnsChoice.AUTO -> "Fastest right now: ${model.fastestDns.name}"
                                    d.secondary != null -> "${d.primary} · ${d.detail}"
                                    else -> d.primary.orEmpty()
                                },
                                maxLines = 1,
                            )
                        },
                        leadingContent = { RadioButton(selected = selected, onClick = null, enabled = enabled) },
                        trailingContent = { LatencyBadge(model.dnsLatencyOf(d)) },
                        modifier = Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton) { model.selectDns(d) },
                    )
                }
            }
            item { CustomDns(model) }
            item {
                Text(
                    if (model.protection != Protection.Off) "Protection is on, so it is using ${model.dnsInUse.name} DNS. Turn it off to choose here."
                    else "Used by Full VPN and DNS only. If the VPN feels slow, switch to DNS only on the Connect screen and pick the lowest number here.",
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            section("Appearance")
            item {
                ListItem(
                    headlineContent = { Text("Theme") },
                    leadingContent = { Icon(Icons.Rounded.Palette, null) },
                    supportingContent = {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            ThemeMode.entries.forEachIndexed { i, t ->
                                SegmentedButton(
                                    selected = t == model.theme,
                                    onClick = { model.updateTheme(t) },
                                    shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                                ) { Text(t.label) }
                            }
                        }
                    },
                )
            }

            section("Servers")
            item { NavItem(Icons.Rounded.Refresh, "Refresh servers", if (model.loading) "Updating…" else model.sourceName) { model.refresh() } }

            section("About")
            item {
                NavItem(Icons.Rounded.PlayCircleOutline, "Show welcome screens", null) { model.replayOnboarding() }
                val uri = LocalUriHandler.current
                NavItem(Icons.Rounded.Policy, "Privacy policy", null) { uri.openUri(PRIVACY_POLICY_URL) }
                // Ads build, in the EEA/UK: the ad consent can be changed at any time.
                if (Ads.privacyOptionsRequired) {
                    val activity = LocalActivity.current
                    NavItem(Icons.Rounded.Tune, "Privacy choices", "Ad consent") { activity?.let(Ads::showPrivacyOptions) }
                }
                // The Play app if it's there, the web page if not.
                NavItem(Icons.Rounded.StarRate, "Rate Quietroute", "On Google Play") {
                    runCatching { uri.openUri("market://details?id=$PLAY_ID") }
                        .onFailure { uri.openUri("https://play.google.com/store/apps/details?id=$PLAY_ID") }
                }
                NavItem(Icons.Rounded.Code, "Source code", "Free software under the GNU GPL") { uri.openUri(SOURCE_CODE_URL) }
                ListItem(
                    headlineContent = { Text("Version") },
                    supportingContent = { Text("2.0 (2)") },
                    leadingContent = { Icon(Icons.Rounded.Info, null) },
                )
            }
            item(key = "navigationBar") { NavigationBarSpacer() }
        }
    }

    if (showProtocols) ProtocolSheet(model) { showProtocols = false }
    if (showSplit) SplitTunnelSheet(model) { showSplit = false }
    if (showProtection) ProtectionSheet(model) { showProtection = false }
    if (showAutoRules) AutoConnectSheet(model) { showAutoRules = false }
    if (showProfiles) ProfilesSheet(model) { showProfiles = false }
}

private fun LazyListScope.section(title: String) {
    item(key = "section:$title") {
        Column {
            HorizontalDivider()
            Text(
                title,
                Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun SwitchItem(icon: ImageVector, title: String, subtitle: String, value: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, null) },
        trailingContent = { Switch(checked = value, onCheckedChange = null) },
        modifier = Modifier.toggleable(value, role = Role.Switch, onValueChange = onChange),
    )
}

/** Phones can stop background apps to save battery. This opens the page where people can allow Quietroute. */
@Composable
private fun BackgroundUseItem() {
    val context = LocalContext.current
    val appDetails = remember { Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)) }
    var unrestricted by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        unrestricted = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
        onPauseOrDispose {}
    }
    NavItem(
        Icons.Rounded.BatteryFull,
        "Background use",
        if (unrestricted) "Battery use is unrestricted" else "Set battery to Unrestricted to keep the VPN on",
    ) {
        context.startActivity(appDetails)
    }
    // Xiaomi phones won't restart a stopped VPN unless Autostart is on, and apps can't read that setting.
    if (Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")) {
        NavItem(Icons.Rounded.RestartAlt, "Autostart", "Turn on so the phone can restart the VPN") {
            val autostart = Intent().setComponent(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            )
            runCatching { context.startActivity(autostart) }.onFailure { context.startActivity(appDetails) }
        }
    }
}

@Composable
private fun NavItem(icon: ImageVector, title: String, value: String?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = value?.let { { Text(it) } },
        leadingContent = { Icon(icon, null) },
        modifier = Modifier.selectable(false, role = Role.Button, onClick = onClick),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProtocolSheet(model: AppModel, dismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet) {
        Text("Protocol", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
        for (p in VpnProtocol.entries) {
            val selected = p == model.protocol
            val count = model.serverCount(p)
            val enabled = selected || count > 0 || model.servers.isEmpty()
            ListItem(
                headlineContent = { Text(p.label) },
                supportingContent = { Text(if (model.servers.isEmpty()) p.detail else "${p.detail} · $count servers") },
                leadingContent = { RadioButton(selected = selected, onClick = null, enabled = enabled) },
                modifier = Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton) {
                    model.updateProtocol(p)
                    scope.launch { sheet.hide() }.invokeOnCompletion { dismiss() }
                },
            )
        }
        Spacer(Modifier.height(24.dp))
        NavigationBarSpacer()
    }
}

@Composable
private fun CustomDns(model: AppModel) {
    var text by rememberSaveable { mutableStateOf(model.customDns) }
    var error by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val save = {
        error = !model.setCustomDns(text)
        if (!error) focus.clearFocus()
    }
    OutlinedTextField(
        value = text,
        onValueChange = { if (it != text) { text = it; error = false } },
        label = { Text("Custom DNS") },
        placeholder = { Text("e.g. 1.1.1.1") },
        leadingIcon = { Icon(Icons.Rounded.Dns, null) },
        trailingIcon = { TextButton(onClick = save, enabled = text.isNotBlank()) { Text("Use") } },
        isError = error,
        supportingText = if (error) {
            { Text("Enter an IPv4 address like 1.1.1.1") }
        } else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
