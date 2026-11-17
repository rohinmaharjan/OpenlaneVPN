package com.openlane.vpn.vpn

/**
 * The iOS tunnel, implemented in Swift (iosApp/iosApp/TunnelController.swift) because it drives
 * NetworkExtension and the Packet Tunnel extension (TunnelKit for OpenVPN, our own code for DNS only).
 */
interface IosTunnel {
    fun setListener(listener: TunnelListener)
    /** Full VPN with an OpenVPN config. [killSwitch] makes iOS block all traffic outside the tunnel. */
    fun startVpn(title: String, config: String, dnsServers: List<String>, killSwitch: Boolean)
    /** DNS only. While DNS only is already on, switches resolver without dropping. */
    fun startDns(id: String, primary: String, secondary: String?, encrypted: Boolean)
    fun stop()
    fun bytesIn(): Long
    fun bytesOut(): Long
    fun lookups(): Long
    /** Last error the tunnel reported (TunnelKit's OpenVPNProviderError name), or null. */
    fun lastError(): String?
    /** "vpn" or "dns|<dns id>" for the saved configuration, or null when there is none. */
    fun activeMode(): String?
}

interface TunnelListener {
    /** NEVPNStatus raw value: 0 invalid, 1 disconnected, 2 connecting, 3 connected, 4 reasserting, 5 disconnecting. */
    fun onStatus(status: Int)
    fun onError(message: String)
}
