package com.quietroute.vpn.ads

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * When the full-screen ad may show. It only ever comes after the user turned the VPN off with the
 * power button, never on opening the app or while connecting, and rarely:
 * - not on the user's first two disconnects, so the first impression is the app, not an ad;
 * - only after a session of at least a minute (a quick on-off is the user fixing something);
 * - at most once every four hours.
 */
object AdRules {
    val MIN_SESSION = 1.minutes
    val GAP = 4.hours
    const val FREE_DISCONNECTS = 2

    /** [disconnects] counts earlier manual disconnects, not this one. [lastShownMs] is 0 if never. */
    fun mayShowAfterDisconnect(nowMs: Long, lastShownMs: Long, disconnects: Int, session: Duration): Boolean =
        disconnects >= FREE_DISCONNECTS &&
            session >= MIN_SESSION &&
            (lastShownMs == 0L || nowMs - lastShownMs >= GAP.inWholeMilliseconds)
}
