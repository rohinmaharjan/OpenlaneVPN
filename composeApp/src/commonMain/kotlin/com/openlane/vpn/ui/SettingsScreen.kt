package com.openlane.vpn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.openlane.vpn.AppModel
import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.model.ThemeMode
import com.openlane.vpn.model.VpnProtocol

@Composable
fun SettingsScreen(model: AppModel) {
    var showProtocols by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(12.dp))
        Text("Settings", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(20.dp))

        SectionLabel("Connection")
        Panel(padding = 0.dp) {
            ToggleRow(Icons.Rounded.AutoMode, "Auto-connect", "Connect when the app opens", model.autoConnect, model::updateAutoConnect)
            Divider()
            ToggleRow(Icons.Rounded.Shield, "Kill switch", "Block internet if the VPN drops", model.killSwitch, model::updateKillSwitch)
            Divider()
            model.engine.openSystemVpnSettings?.let { open ->
                NavRow(Icons.Rounded.Lock, "Always-on VPN", "Android settings", open)
                Divider()
            }
            NavRow(Icons.Rounded.SwapHoriz, "Protocol", model.protocol.label) { showProtocols = !showProtocols }
            if (showProtocols) {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
                    for (p in VpnProtocol.entries) ProtocolOption(p, p == model.protocol) { model.updateProtocol(p); showProtocols = false }
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        SectionLabel("DNS")
        Panel(padding = 0.dp) {
            Column(Modifier.padding(vertical = 6.dp)) {
                for (d in model.dnsChoices) {
                    DnsOption(d, selected = d.id == model.dnsSelection.id, ms = model.dnsLatencyOf(d), auto = d == DnsChoice.AUTO, autoName = model.fastestDns.name) {
                        model.selectDns(d)
                    }
                }
            }
            Divider()
            CustomDns(model)
        }
        Text(
            "Used by Full VPN and DNS only. If the VPN feels slow, switch to DNS only on the Connect screen and pick the lowest number here.",
            Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted,
        )

        Spacer(Modifier.height(20.dp))
        SectionLabel("Appearance")
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Rounded.Palette)
                Spacer(Modifier.width(12.dp))
                Text("Theme", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(12.dp))
            Segmented(ThemeMode.entries, model.theme, { it.label }, model::updateTheme)
        }

        Spacer(Modifier.height(20.dp))
        SectionLabel("Servers")
        Panel(padding = 0.dp) {
            NavRow(Icons.Rounded.Dns, "Refresh servers", if (model.loading) "Updating…" else "VPN Gate") { model.refresh() }
        }

        Spacer(Modifier.height(20.dp))
        SectionLabel("About")
        Panel(padding = 0.dp) {
            if (model.engine.isDemo || model.engine.dnsOnlyIsDemo) {
                InfoRow(
                    Icons.Rounded.Info, "Demo mode",
                    if (model.engine.isDemo) "Connections go through every step and check the server answers, but traffic isn't tunnelled yet."
                    else "Full VPN is real. DNS only is still simulated: it checks the resolver answers but doesn't change your DNS yet.",
                )
                Divider()
            }
            NavRow(Icons.Rounded.PlayCircleOutline, "Show welcome screens", null) { model.replayOnboarding() }
            Divider()
            InfoRow(Icons.Rounded.Info, "Version", "1.0 (1)")
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = 60.dp), color = LocalExtra.current.line)

@Composable
private fun IconTile(icon: ImageVector) {
    Box(
        Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }
}

@Composable
private fun ToggleRow(icon: ImageVector, title: String, subtitle: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            value, onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedThumbColor = Color.White,
                uncheckedBorderColor = Color.Transparent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = MaterialTheme.colorScheme.outline,
            ),
        )
    }
}

@Composable
private fun NavRow(icon: ImageVector, title: String, value: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon)
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = LocalExtra.current.muted)
    }
}

@Composable
private fun InfoRow(icon: ImageVector, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        IconTile(icon)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProtocolOption(p: VpnProtocol, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick, colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary))
        Column {
            Text(p.label, style = MaterialTheme.typography.titleSmall)
            Text(p.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DnsOption(d: DnsChoice, selected: Boolean, ms: Int?, auto: Boolean, autoName: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick, colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary))
        Column(Modifier.weight(1f)) {
            Text(d.name, style = MaterialTheme.typography.titleSmall)
            Text(
                when {
                    auto -> "Fastest right now: $autoName"
                    d.secondary != null -> "${d.primary} · ${d.detail}"
                    else -> d.primary.orEmpty()
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        LatencyPill(ms)
    }
}

@Composable
private fun CustomDns(model: AppModel) {
    var text by remember { mutableStateOf(model.customDns) }
    var error by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val save = {
        error = !model.setCustomDns(text)
        if (!error) focus.clearFocus()
    }
    Column(Modifier.padding(16.dp)) {
        Text("Custom DNS", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier.weight(1f).height(44.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.dp, if (error) LocalExtra.current.danger else Color.Transparent, shape)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (text.isEmpty()) Text("e.g. 1.1.1.1", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodyLarge)
                BasicTextField(
                    text, { if (it != text) { text = it; error = false } }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { save() }, enabled = text.isNotBlank()) { Text("Use") }
        }
        if (error) {
            Spacer(Modifier.height(6.dp))
            Text("Enter an IPv4 address like 1.1.1.1", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.danger)
        }
    }
}
