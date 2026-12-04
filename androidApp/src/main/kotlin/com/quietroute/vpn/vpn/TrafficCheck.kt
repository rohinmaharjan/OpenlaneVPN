package com.quietroute.vpn.vpn

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Small pages that answer 204 with no body; asking them sends nothing about the user. */
private val PROBES = listOf(
    "https://cp.cloudflare.com/generate_204",
    "https://connectivitycheck.gstatic.com/generate_204",
)

/**
 * Whether a small page loads through the VPN. Keeps trying for up to [withinMs], since a fresh tunnel
 * can fail fast for a moment while its routes settle. The request is bound to the VPN network itself,
 * so it tests the tunnel even when split tunneling leaves Quietroute outside it.
 */
suspend fun tunnelPassesTraffic(context: Context, withinMs: Long = 15_000): Boolean = withContext(Dispatchers.IO) {
    if (debugDeadOnce(context)) return@withContext false
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val deadline = System.currentTimeMillis() + withinMs
    do {
        val vpn = vpnNetwork(cm)
        if (vpn != null && PROBES.any { probe(vpn, it) }) return@withContext true
        delay(1_500)
    } while (System.currentTimeMillis() < deadline)
    false
}

@Suppress("DEPRECATION") // allNetworks: the one call that lists a VPN the app's own traffic may not use.
private fun vpnNetwork(cm: ConnectivityManager): Network? =
    cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }

private fun probe(network: Network, url: String): Boolean = runCatching {
    val c = network.openConnection(URL(url)) as HttpURLConnection
    c.useCaches = false
    c.connectTimeout = 4_000
    c.readTimeout = 4_000
    try { c.responseCode in 200..399 } finally { c.disconnect() }
}.getOrDefault(false)

/**
 * Debug builds only, for testing the dead-server swap: while the file `files/debug-dead-next` exists,
 * one server "passes no traffic" (after 15 s, so the first server shows first) and the file is removed.
 * `adb shell run-as com.quietroute.vpn touch files/debug-dead-next`
 */
private suspend fun debugDeadOnce(context: Context): Boolean {
    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return false
    if (!File(context.filesDir, "debug-dead-next").delete()) return false
    delay(15_000)
    return true
}
