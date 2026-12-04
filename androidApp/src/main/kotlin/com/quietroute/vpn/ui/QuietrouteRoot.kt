package com.quietroute.vpn.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.quietroute.vpn.AppModel
import com.quietroute.vpn.ads.Ads

private enum class Tab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector) {
    Connect("Connect", Icons.Outlined.Shield, Icons.Rounded.Shield),
    Locations("Locations", Icons.Outlined.Public, Icons.Rounded.Public),
    Speed("Speed", Icons.Outlined.Speed, Icons.Rounded.Speed),
    Settings("Settings", Icons.Outlined.Settings, Icons.Rounded.Settings),
}

@Composable
fun QuietrouteRoot(model: AppModel) {
    QuietrouteTheme(model.theme) {
        // Welcome screens (skippable), then the VPN disclosure (not skippable), then the app.
        val step = when {
            !model.onboarded -> 0
            !model.vpnConsent -> 1
            else -> 2
        }
        AnimatedContent(step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "root") {
            when (it) {
                0 -> Onboarding(model::finishOnboarding)
                1 -> VpnDisclosure(model::acceptVpnDisclosure)
                else -> Tabs(model)
            }
        }
    }
}

/** A bottom bar on phones, a navigation rail on tablets and unfolded foldables. */
@Composable
private fun Tabs(model: AppModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.Connect) }
    // Ads (in the ads build) start only here, after the welcome screens and the VPN notice.
    val activity = LocalActivity.current
    LaunchedEffect(Unit) { activity?.let(Ads::start) }
    NavigationSuiteScaffold(
        navigationSuiteItems = {
            for (t in Tab.entries) {
                item(
                    selected = t == tab,
                    onClick = { tab = t },
                    icon = { Icon(if (t == tab) t.selectedIcon else t.icon, contentDescription = null) },
                    label = { Text(t.label) },
                )
            }
        },
    ) {
        AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
            when (t) {
                Tab.Connect -> ConnectScreen(model, openLocations = { tab = Tab.Locations }, openDns = { tab = Tab.Settings })
                Tab.Locations -> LocationsScreen(model, done = { tab = Tab.Connect })
                Tab.Speed -> SpeedScreen(model, openLocations = { tab = Tab.Locations })
                Tab.Settings -> SettingsScreen(model)
            }
        }
    }
}
