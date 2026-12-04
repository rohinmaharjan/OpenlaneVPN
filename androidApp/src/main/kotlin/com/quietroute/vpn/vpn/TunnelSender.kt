package com.quietroute.vpn.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Messenger
import android.os.ParcelFileDescriptor
import com.quietroute.openvpn.TunnelHold

/**
 * Runs in OpenVPN's process and hands each tunnel to the kill switch in `:guard`, now or as soon as it
 * starts. It never starts the kill switch: without it, OpenVPN alone decides when the tunnel goes.
 */
internal class TunnelSender(private val context: Context) : TunnelHold.Listener, ServiceConnection {
    @Volatile private var guard: Messenger? = null
    private var bound = false

    @Synchronized private fun bind() {
        if (bound) return
        bound = runCatching {
            context.bindService(Intent(context, KillSwitchService::class.java).setAction(ACTION_GUARD_LINK), this, 0)
        }.isSuccess
    }

    override fun onTunnel(tunnel: ParcelFileDescriptor) {
        try { guard?.sendTunnel(tunnel) } finally { runCatching { tunnel.close() } }
        bind()
    }

    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
        guard = Messenger(binder)
        TunnelHold.offer(this)
    }

    override fun onServiceDisconnected(name: ComponentName?) { guard = null }

    override fun onBindingDied(name: ComponentName?) {
        guard = null
        runCatching { context.unbindService(this) }
        synchronized(this) { bound = false }
        bind()
    }
}
