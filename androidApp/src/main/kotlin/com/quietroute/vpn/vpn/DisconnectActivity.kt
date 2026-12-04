package com.quietroute.vpn.vpn

import android.content.DialogInterface
import android.os.SystemClock
import de.blinkt.openvpn.activities.DisconnectVPN

/** Tells the kill switch and the app that this stop is on purpose, so neither blocks the internet. */
class DisconnectActivity : DisconnectVPN() {
    override fun onClick(dialog: DialogInterface, which: Int) {
        if (which == DialogInterface.BUTTON_POSITIVE) {
            // OpenVPN's "stopped" can reach the app before the guard's "watch ended", so say it here too.
            UserStop.mark()
            KillSwitchService.stop(this)
        }
        super.onClick(dialog, which)
    }
}

/** The notification's Disconnect, seen by the engine in this process. */
internal object UserStop {
    private const val WINDOW_MS = 10_000L
    internal var clock: () -> Long = SystemClock::elapsedRealtime
    @Volatile private var at: Long? = null

    fun mark() { at = clock() }

    /** True if the user asked to disconnect in the last few seconds. */
    fun recent(): Boolean = at?.let { clock() - it in 0..WINDOW_MS } == true

    fun clear() { at = null }
}
