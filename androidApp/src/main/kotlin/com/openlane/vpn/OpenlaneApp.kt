package com.openlane.vpn

import com.openlane.openvpn.TunnelHold
import com.openlane.vpn.vpn.TunnelSender
import de.blinkt.openvpn.core.ICSOpenVPNApplication

/** ics-openvpn needs its application setup: notification channels and the status relay from the VPN process. */
class OpenlaneApp : ICSOpenVPNApplication() {
    override fun onCreate() {
        super.onCreate()
        // Only does anything in OpenVPN's process, the one that opens tunnels.
        TunnelHold.setListener(TunnelSender(this))
    }
}
