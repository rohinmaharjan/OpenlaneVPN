package com.openlane.vpn

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.openlane.vpn.data.PrefsStore
import com.openlane.vpn.data.VpnGateSource
import com.openlane.vpn.vpn.OpenVpnEngine

/**
 * Holds the app for as long as the activity's task lives, so rotating the screen or resizing a
 * window keeps the tunnel, the server list and the measurements instead of rebuilding them.
 */
class OpenlaneViewModel(app: Application) : AndroidViewModel(app) {
    /** Android's "Connection request" dialog runs through the activity that is on screen. */
    val permissions = VpnPermissionBroker()

    val model: AppModel = PrefsStore(app).let { store ->
        AppModel(store, OpenVpnEngine(app, viewModelScope, permissions::ask), VpnGateSource(store), viewModelScope)
    }

    init {
        model.start()
    }
}

/** Passes the VPN permission request to whichever activity is attached; refuses when none is. */
class VpnPermissionBroker {
    var launcher: ((Intent, (Boolean) -> Unit) -> Unit)? = null

    fun ask(intent: Intent, done: (Boolean) -> Unit) {
        launcher?.invoke(intent, done) ?: done(false)
    }
}
