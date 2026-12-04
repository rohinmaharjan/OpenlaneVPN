package com.quietroute.openvpn;

import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.IOException;

/**
 * Keeps a second copy of the tunnel's file descriptor while OpenVPN runs with the kill switch on, and
 * offers it to a {@link Listener}. Android takes the VPN down as soon as its interface disappears, which
 * is when the last copy closes, so a copy in another process keeps traffic inside the VPN if OpenVPN dies.
 *
 * Called by OpenVPNService (see patchEngine in openvpn/build.gradle.kts), in OpenVPN's process.
 */
public final class TunnelHold {
    public interface Listener {
        /** Called on any thread. The listener owns {@code tunnel} and must close it. */
        void onTunnel(ParcelFileDescriptor tunnel);
    }

    private static Listener listener;
    private static ParcelFileDescriptor held;

    private TunnelHold() {}

    public static synchronized void setListener(Listener value) { listener = value; }

    /** OpenVPN opened a tunnel. With {@code hold} off, OpenVPN must be able to take it down by itself. */
    public static void opened(ParcelFileDescriptor tunnel, boolean hold) {
        Listener target;
        synchronized (TunnelHold.class) {
            ParcelFileDescriptor previous = held;
            held = tunnel != null && hold ? copy(tunnel) : null;
            close(previous);
            target = held != null ? listener : null;
        }
        if (target != null) offer(target);
    }

    /** Offers the current tunnel, if there is one, to a listener that has just become reachable. */
    public static void offer(Listener target) {
        ParcelFileDescriptor copy;
        synchronized (TunnelHold.class) { copy = held != null ? copy(held) : null; }
        if (copy != null) target.onTunnel(copy);
    }

    /** OpenVPN stopped. */
    public static synchronized void ended() {
        close(held);
        held = null;
    }

    private static ParcelFileDescriptor copy(ParcelFileDescriptor tunnel) {
        try {
            return tunnel.dup();
        } catch (IOException | IllegalStateException e) {
            Log.w("QuietrouteTunnel", "Couldn't keep the tunnel", e);
            return null;
        }
    }

    private static void close(ParcelFileDescriptor tunnel) {
        if (tunnel == null) return;
        try { tunnel.close(); } catch (IOException ignored) {}
    }
}
