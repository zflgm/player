package com.zflgm.player.core.media.network

import com.zflgm.player.core.media.network.clients.SmbClient
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkProtocol
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkClientFactoryTest {

    private val factory = DefaultNetworkClientFactory()

    @Test
    fun `factory creates an SMB client`() {
        val connection = NetworkConnection(
            name = NetworkProtocol.SMB.name,
            protocol = NetworkProtocol.SMB,
            host = "host",
            path = "share",
        )
        assertTrue(factory.create(connection) is SmbClient)
    }
}
