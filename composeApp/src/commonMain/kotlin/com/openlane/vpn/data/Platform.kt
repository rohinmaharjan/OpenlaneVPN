package com.openlane.vpn.data

/** Downloads a URL as text (blocking work is moved off the main thread). */
expect suspend fun httpGetText(url: String): String

/** How long a TCP connection to ip:port takes, in milliseconds, or null if it fails or times out. */
expect suspend fun tcpConnectMillis(ip: String, port: Int, timeoutMs: Int): Int?

/** Small persistent key-value store (SharedPreferences on Android, NSUserDefaults on iOS). */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

/** Downloads [url] and throws the body away, returning how many bytes arrived. Never cached. */
expect suspend fun httpDrain(url: String): Long

/** POSTs [size] bytes of zeros to [url]. */
expect suspend fun httpUpload(url: String, size: Int)
