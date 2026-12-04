package com.quietroute.vpn.vpn

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import com.quietroute.vpn.model.NetworkKind

/** Reports the real network underneath any VPN, for the auto-connect rules. */
class NetworkWatcher(context: Context, private val onChange: (NetworkKind, String?) -> Unit) {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val report = Runnable {
        val kind = currentKind()
        onChange(kind, if (kind == NetworkKind.Wifi) currentWifiName(app) else null)
    }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = schedule()
        override fun onLost(network: Network) = schedule()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = schedule()
    }

    private fun schedule() {
        main.removeCallbacks(report)
        main.postDelayed(report, 300)
    }

    fun start() {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching { connectivity.registerNetworkCallback(request, callback) }
        schedule()
    }

    fun stop() {
        main.removeCallbacks(report)
        runCatching { connectivity.unregisterNetworkCallback(callback) }
    }

    @Suppress("DEPRECATION") // the replacement gives no list of the networks underneath a VPN
    private fun currentKind(): NetworkKind {
        val all = connectivity.allNetworks.mapNotNull(connectivity::getNetworkCapabilities).filter {
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        return when {
            all.any { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } -> NetworkKind.Wifi
            all.any { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } -> NetworkKind.Mobile
            all.isNotEmpty() -> NetworkKind.Other
            else -> NetworkKind.None
        }
    }
}

fun hasWifiNamePermission(context: Context) =
    context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** The Wi-Fi name, or null when Android hides it (no location permission, or location is off). */
@Suppress("DEPRECATION") // the replacement only reports the name to a callback registered with location flags
fun currentWifiName(context: Context): String? {
    if (!hasWifiNamePermission(context)) return null
    val name = context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid ?: return null
    return name.removeSurrounding("\"").takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
}
