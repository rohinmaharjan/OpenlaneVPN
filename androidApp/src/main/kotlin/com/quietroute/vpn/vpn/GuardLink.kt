package com.quietroute.vpn.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException

/**
 * DNS only and the kill switch run in their own `:guard` process, so they outlive the app.
 * These two classes carry their state to the app and the app's "stop" back to them.
 */
private const val MSG_HELLO = 1
private const val MSG_STATE = 2
private const val MSG_STOP = 3
private const val MSG_TUNNEL = 4
private const val KEY_TUNNEL = "tunnel"

internal const val ACTION_GUARD_LINK = "com.quietroute.vpn.GUARD_LINK"

/** The service's end. Sends [snapshot] to every connected app, on connect and on each [publish]. */
internal class GuardHost(
    private val snapshot: () -> Bundle,
    private val onTunnel: (ParcelFileDescriptor) -> Unit = { runCatching { it.close() } },
    private val onStop: () -> Unit,
) {
    private val clients = mutableListOf<Messenger>()
    private val messenger = Messenger(
        Handler(Looper.getMainLooper()) { message ->
            when (message.what) {
                MSG_HELLO -> message.replyTo?.let { client -> clients += client; send(client) }
                MSG_STOP -> onStop()
                MSG_TUNNEL -> tunnelIn(message.data)?.let(onTunnel)
            }
            true
        },
    )

    val binder: IBinder get() = messenger.binder

    fun publish() { clients.removeAll { !send(it) } }

    private fun send(client: Messenger): Boolean = try {
        client.send(Message.obtain(null, MSG_STATE).apply { data = snapshot() })
        true
    } catch (_: RemoteException) {
        false
    }
}

/**
 * The app's end. It never starts the service. [onState] gets each update on the main thread,
 * and null when the service is gone.
 */
internal class GuardLink(
    private val context: Context,
    private val service: Class<*>,
    private val onState: (Bundle?) -> Unit,
) {
    private var remote: Messenger? = null
    private val incoming = Messenger(
        Handler(Looper.getMainLooper()) { message ->
            if (message.what == MSG_STATE) onState(message.data)
            true
        },
    )

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val messenger = Messenger(binder)
            remote = messenger
            runCatching { messenger.send(Message.obtain(null, MSG_HELLO).apply { replyTo = incoming }) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
            onState(null)
        }

        override fun onBindingDied(name: ComponentName?) {
            close()
            onState(null)
            open()
        }
    }

    /** Connects whenever the service is running. */
    fun open() {
        context.bindService(Intent(context, service).setAction(ACTION_GUARD_LINK), connection, 0)
    }

    fun close() {
        remote = null
        runCatching { context.unbindService(connection) }
    }

    /** False when the service couldn't be reached. */
    fun sendStop(): Boolean {
        val messenger = remote ?: return false
        return runCatching { messenger.send(Message.obtain(null, MSG_STOP)) }.isSuccess
    }
}

/** The OpenVPN process's end: gives the kill switch a copy of the tunnel to keep open. */
internal fun Messenger.sendTunnel(tunnel: ParcelFileDescriptor): Boolean = runCatching {
    send(Message.obtain(null, MSG_TUNNEL).apply { data = Bundle().apply { putParcelable(KEY_TUNNEL, tunnel) } })
}.isSuccess

@Suppress("DEPRECATION") // the typed getParcelable needs Android 13
private fun tunnelIn(data: Bundle): ParcelFileDescriptor? = data.getParcelable(KEY_TUNNEL)
