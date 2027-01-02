package com.zflgm.player.core.model

import java.io.Serializable

enum class NetworkProtocol(val defaultPort: Int) {
    SMB(445),
}

/**
 * A saved connection to an SMB share.
 *
 * [path] is the share name; usernames/passwords are stored encrypted by the repository.
 */
data class NetworkConnection(
    val id: Long = 0,
    val name: String,
    val protocol: NetworkProtocol = NetworkProtocol.SMB,
    val host: String,
    val port: Int? = null,
    val path: String = "",
    val username: String = "",
    val password: String = "",
) : Serializable {

    val effectivePort: Int get() = port ?: protocol.defaultPort

    val isAnonymous: Boolean get() = username.isBlank()

    companion object {
        val sample = NetworkConnection(
            id = 1,
            name = "Home NAS",
            protocol = NetworkProtocol.SMB,
            host = "192.168.1.10",
            path = "Media",
            username = "guest",
        )
    }
}
