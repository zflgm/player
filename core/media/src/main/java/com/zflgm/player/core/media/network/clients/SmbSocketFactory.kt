package com.zflgm.player.core.media.network.clients

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * Socket options for SMB video transfers. Android's default TCP buffers are often only 128–512 KiB,
 * which caps a high-bitrate 4K stream at Wi-Fi RTT. A larger receive window plus TCP_NODELAY lets
 * the four rolling 1 MiB READs keep the pipe full instead of waiting for round trips.
 */
internal object SmbSocketFactory : SocketFactory() {

    private const val SO_RCVBUF = 2 * 1024 * 1024
    private const val SO_SNDBUF = 512 * 1024
    private const val CONNECT_TIMEOUT_MS = 8_000

    private fun Socket.tuned(): Socket = apply {
        runCatching { keepAlive = true }
        runCatching { tcpNoDelay = true }
        runCatching { receiveBufferSize = SO_RCVBUF }
        runCatching { sendBufferSize = SO_SNDBUF }
    }

    override fun createSocket(): Socket = getDefault().createSocket().tuned()

    override fun createSocket(host: String, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS) }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        createSocket().apply {
            bind(InetSocketAddress(localHost, localPort))
            connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        }

    override fun createSocket(host: InetAddress, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS) }

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket = createSocket().apply {
        bind(InetSocketAddress(localAddress, localPort))
        connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
    }
}
