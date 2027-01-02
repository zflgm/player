package com.zflgm.player.core.media.network

import com.zflgm.player.core.media.network.clients.SmbClient
import com.zflgm.player.core.model.NetworkConnection
import org.koin.core.annotation.Single

@Single
class DefaultNetworkClientFactory : NetworkClientFactory {
    override fun create(connection: NetworkConnection): NetworkClient = SmbClient(connection)
}
