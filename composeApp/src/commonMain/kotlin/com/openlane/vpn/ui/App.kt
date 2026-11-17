package com.openlane.vpn.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.openlane.vpn.AppModel
import com.openlane.vpn.model.ThemeMode

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Connect", Icons.Rounded.Shield),
    Servers("Locations", Icons.Rounded.Public),
    Speed("Speed", Icons.Rounded.Speed),
    Settings("Settings", Icons.Rounded.Settings),
}

@Composable
fun App(model: AppModel) {
    val dark = when (model.theme) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    LaunchedEffect(Unit) { model.start() }
    OpenlaneTheme(dark) {
        AnimatedContent(model.onboarded, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "root") { done ->
            if (!done) Onboarding(model::finishOnboarding) else Main(model)
        }
    }
}

@Composable
private fun Main(model: AppModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                HorizontalDivider(color = LocalExtra.current.line)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = androidx.compose.ui.unit.Dp(0f)) {
                    for (t in Tab.entries) {
                        NavigationBarItem(
                            selected = t == tab,
                            onClick = { tab = t },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = LocalExtra.current.muted,
                                unselectedTextColor = LocalExtra.current.muted,
                            ),
                        )
                    }
                }
            }
        },
    ) { pad ->
        AnimatedContent(tab, Modifier.fillMaxSize().padding(pad), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
            when (t) {
                Tab.Home -> HomeScreen(model, openServers = { tab = Tab.Servers }, openDns = { tab = Tab.Settings })
                Tab.Servers -> ServersScreen(model) { tab = Tab.Home }
                Tab.Speed -> SpeedScreen(model) { tab = Tab.Servers }
                Tab.Settings -> SettingsScreen(model)
            }
        }
    }
}
