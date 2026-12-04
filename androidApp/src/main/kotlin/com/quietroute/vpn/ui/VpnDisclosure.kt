package com.quietroute.vpn.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp

const val PRIVACY_POLICY_URL = "https://rohinmaharjan.com.np/quietroute/privacy.html"
const val SOURCE_CODE_URL = "https://github.com/rohinmaharjan/QuietrouteVPN"
const val PLAY_ID = "com.quietroute.vpn"

private data class Point(val icon: ImageVector, val title: String, val body: String)

private val points = listOf(
    Point(Icons.Rounded.Lock, "Quietroute creates a VPN on this phone",
        "It uses Android's VpnService. In Full VPN, all your apps' internet traffic is encrypted and sent " +
            "through the VPN server you pick, except apps you leave out with split tunneling."),
    Point(Icons.Rounded.Public, "The servers are run by others",
        "Servers come from VPN Gate, a public network run by volunteers, not by Quietroute. The server you use " +
            "sees your IP address and the sites your apps connect to, but not the content of secure (HTTPS) pages."),
    Point(Icons.Rounded.Dns, "DNS only sends just lookups",
        "In DNS only mode, only your apps' DNS lookups go through the VPN, to the DNS provider you choose. " +
            "The rest of your traffic is not routed through the VPN."),
    Point(Icons.Rounded.VisibilityOff, "We don't collect your data",
        "Quietroute doesn't send your traffic, browsing or personal data to us, and has no ads or tracking. " +
            "Your settings and speed test results stay on this phone."),
)

/**
 * The disclosure Google Play requires before an app uses VpnService. It comes after the welcome screens
 * and can't be skipped: nothing connects until it is accepted (AppModel.vpnConsent).
 */
@Composable
fun VpnDisclosure(accept: () -> Unit) {
    val activity = LocalActivity.current
    val uri = LocalUriHandler.current
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.weight(1f).widthIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(top = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(96.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Shield, null, Modifier.size(48.dp)) }
                }
                Spacer(Modifier.height(24.dp))
                Text("Before you connect", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Please read how Quietroute uses the VPN.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(24.dp))
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    for (p in points) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Icon(p.icon, null, Modifier.padding(top = 2.dp).size(24.dp), tint = MaterialTheme.colorScheme.primary)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(p.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    p.body,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = { uri.openUri(PRIVACY_POLICY_URL) }, Modifier.padding(top = 12.dp)) {
                    Text("Read the privacy policy")
                }
                Spacer(Modifier.height(16.dp))
            }
            Column(
                Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = accept, Modifier.fillMaxWidth().height(56.dp)) { Text("Agree and continue") }
                // Quietroute can't work without a VPN, so declining closes the app; it asks again next time.
                OutlinedButton(onClick = { activity?.finish() }, Modifier.fillMaxWidth().height(48.dp)) { Text("Not now") }
            }
        }
    }
}
