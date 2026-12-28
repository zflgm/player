package com.zflgm.player.core.data.repository

import com.zflgm.player.core.data.security.SecretCipher
import com.zflgm.player.core.database.dao.NetworkConnectionDao
import com.zflgm.player.core.database.entities.NetworkConnectionEntity
import com.zflgm.player.core.media.network.datasource.VideoCache
import com.zflgm.player.core.model.NetworkAuthentication
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single

@Single
class LocalNetworkConnectionRepository(
    private val networkConnectionDao: NetworkConnectionDao,
    private val secretCipher: SecretCipher,
    private val videoCache: VideoCache,
) : NetworkConnectionRepository {

    override fun getConnections(): Flow<List<NetworkConnection>> =
        networkConnectionDao.getAll().map { entities -> entities.map { it.toModel() } }

    override suspend fun getConnection(id: Long): NetworkConnection? =
        networkConnectionDao.getById(id)?.toModel()

    override suspend fun upsert(connection: NetworkConnection): Long =
        networkConnectionDao.upsert(connection.toEntity())

    override suspend fun delete(id: Long) {
        networkConnectionDao.deleteById(id)
        // Chunks are keyed by URI and every URI of this connection carries its id, so they would be
        // unreachable once the row is gone: reclaim the space right away instead of waiting for LRU.
        withContext(Dispatchers.IO) { videoCache.removeConnection(id) }
    }

    private fun NetworkConnectionEntity.toModel() = NetworkConnection(
        id = id,
        name = name,
        protocol = runCatching { NetworkProtocol.valueOf(protocol) }.getOrDefault(NetworkProtocol.SMB),
        host = host,
        port = port,
        path = path,
        username = username,
        password = secretCipher.decrypt(password),
        useHttps = useHttps,
        authentication = runCatching { NetworkAuthentication.valueOf(authentication) }
            .getOrDefault(NetworkAuthentication.PASSWORD),
        privateKeyFileName = privateKeyFileName,
        privateKeyPassphrase = secretCipher.decrypt(privateKeyPassphrase),
        hostKeyFingerprint = hostKeyFingerprint,
    )

    private fun NetworkConnection.toEntity() = NetworkConnectionEntity(
        id = id,
        name = name,
        protocol = protocol.name,
        host = host,
        port = port,
        path = path,
        username = username,
        password = secretCipher.encrypt(password),
        useHttps = useHttps,
        authentication = authentication.name,
        privateKeyFileName = privateKeyFileName,
        privateKeyPassphrase = secretCipher.encrypt(privateKeyPassphrase),
        hostKeyFingerprint = hostKeyFingerprint,
    )
}
