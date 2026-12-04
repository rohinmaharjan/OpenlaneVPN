package com.quietroute.vpn.vpn

import kotlin.test.AfterTest
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.BeforeTest
import kotlin.test.Test

class UserStopTest {
    private var now = 1_000L

    @BeforeTest fun setUp() { UserStop.clock = { now }; UserStop.clear() }
    @AfterTest fun tearDown() { UserStop.clear() }

    @Test fun `nothing marked is not a user stop`() = assertFalse(UserStop.recent())

    @Test fun `a fresh mark is a user stop`() {
        UserStop.mark(); now += 300
        assertTrue(UserStop.recent())
    }

    @Test fun `an old mark no longer counts`() {
        UserStop.mark(); now += 10_001
        assertFalse(UserStop.recent())
    }

    @Test fun `a new connection clears it`() {
        UserStop.mark(); UserStop.clear()
        assertFalse(UserStop.recent())
    }
}
