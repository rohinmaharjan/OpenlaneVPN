package com.openlane.vpn

import de.blinkt.openvpn.core.ICSOpenVPNApplication

/** ics-openvpn needs its application setup: notification channels and the status relay from the VPN process. */
class OpenlaneApp : ICSOpenVPNApplication()
