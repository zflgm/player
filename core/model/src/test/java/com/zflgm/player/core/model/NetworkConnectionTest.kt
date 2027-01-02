package com.zflgm.player.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkConnectionTest {
    @Test
    fun `SMB defaults to port 445`() {
        assertEquals(445, NetworkProtocol.SMB.defaultPort)
    }

    @Test
    fun `network connection keeps username and password fields`() {
        val connection = NetworkConnection.sample
        assertEquals(NetworkProtocol.SMB, connection.protocol)
        assertEquals("guest", connection.username)
        assertEquals(445, connection.effectivePort)
    }
}
