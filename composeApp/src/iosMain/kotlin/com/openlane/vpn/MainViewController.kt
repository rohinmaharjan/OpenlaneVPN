package com.openlane.vpn

import androidx.compose.ui.window.ComposeUIViewController
import com.openlane.vpn.data.VpnGateSource
import com.openlane.vpn.ui.App
import com.openlane.vpn.vpn.DemoVpnEngine
import com.openlane.vpn.vpn.IosTunnel
import com.openlane.vpn.vpn.IosVpnEngine
import kotlinx.coroutines.MainScope

/** [tunnel] is null in the simulator, which can't run VPNs; the app then uses demo mode. */
fun MainViewController(tunnel: IosTunnel?) = MainScope().let { scope ->
    val store = IosStore()
    val engine = if (tunnel != null) IosVpnEngine(tunnel, scope) else DemoVpnEngine(scope)
    val model = AppModel(store, engine, VpnGateSource(store), scope)
    ComposeUIViewController { App(model) }
}
