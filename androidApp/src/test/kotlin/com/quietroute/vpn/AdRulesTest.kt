package com.quietroute.vpn

import com.quietroute.vpn.ads.AdRules
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AdRulesTest {
    private val now = 1_800_000_000_000L
    private val session = 10.minutes

    @Test fun `never on the first two disconnects`() {
        assertFalse(AdRules.mayShowAfterDisconnect(now, 0L, disconnects = 0, session))
        assertFalse(AdRules.mayShowAfterDisconnect(now, 0L, disconnects = 1, session))
        assertTrue(AdRules.mayShowAfterDisconnect(now, 0L, disconnects = 2, session))
    }

    @Test fun `not after a quick on and off`() {
        assertFalse(AdRules.mayShowAfterDisconnect(now, 0L, disconnects = 5, session = 30.seconds))
        assertTrue(AdRules.mayShowAfterDisconnect(now, 0L, disconnects = 5, session = 1.minutes))
    }

    @Test fun `at most once every four hours`() {
        val shown = now - 3.hours.inWholeMilliseconds
        assertFalse(AdRules.mayShowAfterDisconnect(now, shown, disconnects = 5, session))
        val longAgo = now - 4.hours.inWholeMilliseconds
        assertTrue(AdRules.mayShowAfterDisconnect(now, longAgo, disconnects = 5, session))
    }
}
