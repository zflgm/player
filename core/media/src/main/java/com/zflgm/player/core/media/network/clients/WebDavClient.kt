package com.zflgm.player.core.media.network.clients

import com.thegrizzlylabs.sardineandroid.Sardine
import com.thegrizzlylabs.sardineandroid.impl.OkHttpSardine
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.PrefetchInputStream
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * WebDAV client backed by sardine-android for listing and OkHttp for range-based streaming.
 * Browse paths are relative to [NetworkConnection.path] (the base path on the server).
 */
class WebDavClient(private val connection: NetworkConnection) : NetworkClient {

    private var sardine: Sardine? = null

    // Explicit timeouts: OkHttp's 10s default read timeout cuts weak-Wi-Fi streams mid-playback.
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    override val rootPath: String = ""

    private val scheme get() = if (connection.useHttps) "https" else "http"

    private fun buildUrl(path: String, isDirectory: Boolean = false): String {
        val base = connection.path.trim('/')
        val clean = path.trim('/')
        val authority = "$scheme://${connection.host}:${connection.effectivePort}"
        val url = when {
            clean.isEmpty() -> if (base.isEmpty()) "$authority/" else "$authority/$base"
            base.isEmpty() -> "$authority/$clean"
            else -> "$authority/$base/$clean"
        }
        return if (isDirectory && !url.endsWith("/")) "$url/" else url
    }

    override suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val client = OkHttpSardine()
            if (!connection.isAnonymous) client.setCredentials(connection.username, connection.password)
            client.exists(buildUrl("", isDirectory = true))
            sardine = client
        }
    }

    override suspend fun disconnect() {
        sardine = null
    }

    override fun isConnected(): Boolean = sardine != null

    override suspend fun listFiles(path: String): Result<List<NetworkFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val client = sardine ?: error("Not connected")
            client.list(buildUrl(path, isDirectory = true)).drop(1).map { resource ->
                val name = resource.name ?: ""
                NetworkFile(
                    name = name,
                    path = if (path.isBlank()) name else "${path.trimEnd('/')}/$name",
                    isDirectory = resource.isDirectory,
                    size = resource.contentLength ?: 0,
                    modified = resource.modified?.time,
                )
            }
        }
    }

    override suspend fun fileSize(path: String): Long = withContext(Dispatchers.IO) {
        runCatching {
            val client = sardine ?: error("Not connected")
            client.list(buildUrl(path), 0).firstOrNull { !it.isDirectory }?.contentLength ?: -1L
        }.getOrDefault(-1L)
    }

    override suspend fun deleteFile(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val client = sardine ?: error("Not connected")
            client.delete(buildUrl(path))
        }
    }

    override suspend fun deletePath(path: String, isDirectory: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val client = sardine ?: error("Not connected")
            val clean = normalizeRelativeRemotePath(path)
            check(clean.isNotEmpty()) { "Refusing to delete the connection root" }
            client.delete(buildUrl(clean, isDirectory = isDirectory))
        }
    }

    override suspend fun createDirectory(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val client = sardine ?: error("Not connected")
            val clean = normalizeRelativeRemotePath(path)
            check(clean.isNotEmpty()) { "Refusing to create the connection root" }
            client.createDirectory(buildUrl(clean, isDirectory = true))
        }
    }

    override suspend fun renamePath(
        sourcePath: String,
        destinationPath: String,
        isDirectory: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val client = sardine ?: error("Not connected")
            val source = normalizeRelativeRemotePath(sourcePath)
            val destination = normalizeRelativeRemotePath(destinationPath)
            check(source.isNotEmpty() && destination.isNotEmpty()) { "Refusing to move the connection root" }
            client.move(
                buildUrl(source, isDirectory = isDirectory),
                buildUrl(destination, isDirectory = isDirectory),
                false,
            )
        }
    }

    override suspend fun openStream(path: String, offset: Long): InputStream = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(buildUrl(path))
        if (!connection.isAnonymous) {
            builder.header("Authorization", Credentials.basic(connection.username, connection.password))
        }
        if (offset > 0) builder.header("Range", "bytes=$offset-")
        val response = httpClient.newCall(builder.build()).execute()
        if (!response.isSuccessful || (offset > 0 && response.code != 206)) {
            response.close()
            error("WebDAV request failed or ignored Range: ${response.code}")
        }
        val body = response.body?.byteStream() ?: run {
            response.close()
            error("Empty WebDAV response body")
        }
        PrefetchInputStream(
            reader = { _, buffer, destOffset, length -> body.read(buffer, destOffset, length) },
            startOffset = offset,
            readers = 1,
            onClosed = {
                runCatching { body.close() }
                runCatching { response.close() }
            },
        )
    }

    private companion object {
        const val CONNECT_TIMEOUT_SECONDS = 15L
        const val READ_TIMEOUT_SECONDS = 30L
    }
}
