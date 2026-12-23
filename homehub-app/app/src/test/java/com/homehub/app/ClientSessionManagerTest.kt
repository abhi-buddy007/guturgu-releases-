package com.homehub.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ClientSessionManagerTest {

    @Test
    fun formatRemaining_indefiniteModeReturnsInfinity() {
        ClientSessionManager.sessionMode = "indefinite"
        ClientSessionManager.sessionRemainingMs = 60_000L
        assertEquals("∞", ClientSessionManager.formatRemaining())
    }

    @Test
    fun formatRemaining_timedModeFormatsMinutesAndSeconds() {
        ClientSessionManager.sessionMode = "timed"
        ClientSessionManager.sessionRemainingMs = 125_000L
        assertEquals("02:05", ClientSessionManager.formatRemaining())
    }
}
