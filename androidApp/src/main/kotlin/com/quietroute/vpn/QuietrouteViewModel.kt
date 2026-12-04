package com.quietroute.vpn

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.quietroute.vpn.vpn.QuickControls
import kotlinx.coroutines.launch
import com.quietroute.vpn.data.PrefsStore
import com.quietroute.vpn.data.VpnGateSource
import com.quietroute.vpn.vpn.OpenVpnEngine
import com.quietroute.vpn.vpn.tunnelPassesTraffic

/**
 * Holds the app for as long as the activity's task lives, so rotating the screen or resizing a
 * window keeps the tunnel, the server list and the measurements instead of rebuilding them.
 */
class QuietrouteViewModel(app: Application) : AndroidViewModel(app) {
    /** Android's "Connection request" dialog runs through the activity that is on screen. */
    val permissions = VpnPermissionBroker()

    private val engine = OpenVpnEngine(app, viewModelScope, permissions::ask)

    val model: AppModel = PrefsStore(app).let { store ->
        AppModel(store, engine, VpnGateSource(store), viewModelScope, trafficCheck = { tunnelPassesTraffic(app) })
    }

    init {
        model.start()
        QuickControls.toggleNow = model::quickToggle
        viewModelScope.launch { model.engine.state.collect { QuickControls.publish(app, it) } }
    }

    override fun onCleared() {
        QuickControls.toggleNow = null
        engine.close()
    }
}

/** Passes the VPN permission request to whichever activity is attached; refuses when none is. */
class VpnPermissionBroker {
    var launcher: ((Intent, (Boolean) -> Unit) -> Unit)? = null

    fun ask(intent: Intent, done: (Boolean) -> Unit) {
        launcher?.invoke(intent, done) ?: done(false)
    }
}
