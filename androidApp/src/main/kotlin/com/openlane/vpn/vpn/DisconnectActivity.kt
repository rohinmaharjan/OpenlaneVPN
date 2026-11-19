package com.openlane.vpn.vpn

import android.content.DialogInterface
import de.blinkt.openvpn.activities.DisconnectVPN

/** Tells the kill switch that this stop is on purpose, so it doesn't block the internet. */
class DisconnectActivity : DisconnectVPN() {
    override fun onClick(dialog: DialogInterface, which: Int) {
        if (which == DialogInterface.BUTTON_POSITIVE) KillSwitchService.stop(this)
        super.onClick(dialog, which)
    }
}
