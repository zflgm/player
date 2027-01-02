package com.zflgm.player.core.media.network

import android.net.Uri
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkProtocol
import java.util.Collections
import java.util.UUID

/**
 * Playback URIs for files reached over SMB.
 *
 * A file on a *saved* connection gets `smb://192.168.1.10/Movies/foo.mkv?cid=3`. The same file
 * always produces the same URI, which matters because the player stores playback position and
 * history keyed by the media id. The connection id is carried in the query rather than inferred
 * from the host, so two connections to the same server stay distinct.
 *
 * A URI *without* `cid` — one the user typed or another app handed over — is resolved by
 * [adHocTargetOf] straight from its own parts, so `smb://user:pass@host/share/clip.mp4` plays
 * without saving a connection first.
 *
 * SMB addresses a file as `<share>/<path>`; the share belongs to the connection while the rest is
 * the file path relative to the share.
 */
object NetworkUri {

    private const val CONNECTION_ID_PARAM = "cid"
    private const val SUBFOLDERS_PARAM = "subdirs"
    private const val SESSION_ID_PARAM = "sid"

    private const val SCHEME_SMB = "smb"

    /** The connection to play through and the path to open on it. */
    data class Target(val connection: NetworkConnection, val filePath: String)

    /** Every scheme these URIs use, for telling network media items from local ones. */
    val schemes: Set<String> = setOf(SCHEME_SMB)

    fun isNetworkUri(uri: Uri): Boolean = uri.scheme?.lowercase() in schemes

    fun isSmbUri(uri: Uri): Boolean = uri.scheme?.lowercase() == SCHEME_SMB

    fun schemeOf(connection: NetworkConnection): String = SCHEME_SMB

    fun build(connection: NetworkConnection, filePath: String): Uri = Uri.Builder()
        .scheme(schemeOf(connection))
        .encodedAuthority(
            if (connection.port != null) "${connection.host}:${connection.port}" else connection.host,
        )
        .apply { filePath.split('/').filter(String::isNotEmpty).forEach(::appendPath) }
        .appendQueryParameter(CONNECTION_ID_PARAM, connection.id.toString())
        .build()

    fun connectionIdOf(uri: Uri): Long? =
        uri.getQueryParameter(CONNECTION_ID_PARAM)?.toLongOrNull()

    /**
     * A snapshot playlist's `source`: the folder it was taken from plus whether the scan walked
     * sub-folders, so a refresh re-scans exactly what the user agreed to.
     */
    fun snapshotSource(connection: NetworkConnection, folderPath: String, recursive: Boolean): String =
        build(connection, folderPath).buildUpon()
            .appendQueryParameter(SUBFOLDERS_PARAM, recursive.toString())
            .build()
            .toString()

    fun isRecursiveSnapshot(uri: Uri): Boolean =
        uri.getQueryParameter(SUBFOLDERS_PARAM)?.toBoolean() ?: true

    /**
     * The folder that holds [uri], expressed as a snapshot-style source so it can be re-scanned.
     *
     * Playlists that only kept the files (no recorded folders) fall back to this: every linked
     * folder is derived from where its items live. Null for a file sitting at the root of a share,
     * or for a URI that names no saved connection.
     */
    fun parentFolderSourceOf(uri: Uri): String? {
        val connectionId = connectionIdOf(uri) ?: return null
        val segments = uri.pathSegments.filter(String::isNotEmpty)
        if (segments.size <= 1) return null
        return Uri.Builder()
            .scheme(uri.scheme)
            .encodedAuthority(uri.encodedAuthority)
            .apply { segments.dropLast(1).forEach(::appendPath) }
            .appendQueryParameter(CONNECTION_ID_PARAM, connectionId.toString())
            .appendQueryParameter(SUBFOLDERS_PARAM, false.toString())
            .build()
            .toString()
    }

    /** Restores the path in the form the SMB client expects (relative to the share). */
    @Suppress("UNUSED_PARAMETER")
    fun filePathOf(uri: Uri, protocol: NetworkProtocol = NetworkProtocol.SMB): String =
        uri.pathSegments.joinToString("/")

    /**
     * Builds a throwaway connection for an SMB URI that names its own server, e.g.
     * `smb://user:pass@host/share/dir/clip.mkv`. Credentials come from the user info; leaving it
     * out connects anonymously. Returns null if the URI is not one this can serve.
     *
     * Sanitized URIs (no user info, carrying `sid`) resolve through [sanitizeForTransport]'s
     * in-memory session instead; a stale sid resolves to null rather than falling back to an
     * anonymous connection that would just fail authentication confusingly.
     */
    fun adHocTargetOf(uri: Uri): Target? {
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != SCHEME_SMB) return null
        val host = uri.host?.takeIf(String::isNotBlank) ?: return null
        val segments = uri.pathSegments.filter(String::isNotEmpty)
        if (segments.isEmpty()) return null

        val root = segments.first()
        val fileSegments = segments.drop(1)
        if (fileSegments.isEmpty()) return null

        val sessionId = uri.getQueryParameter(SESSION_ID_PARAM)
        val connection = if (sessionId != null) {
            adHocSessions[sessionId] ?: return null
        } else {
            val userInfo = uri.userInfo?.let(Uri::decode).orEmpty()
            NetworkConnection(
                id = AD_HOC_ID,
                name = host,
                protocol = NetworkProtocol.SMB,
                host = host,
                port = uri.port.takeIf { it > 0 },
                path = root,
                username = userInfo.substringBefore(':'),
                password = userInfo.substringAfter(':', missingDelimiterValue = ""),
            )
        }
        return Target(
            connection = connection,
            filePath = fileSegments.joinToString("/"),
        )
    }

    /**
     * Strips user info from a network URI before it enters an Intent, MediaItem, media id,
     * media session or playback history. Credentials are parked in this process' memory under a
     * random session id the returned URI carries instead, so nothing parceled, logged or
     * broadcast can expose them. Returns [uri] unchanged when there is nothing to strip.
     *
     * The tradeoff is deliberate: an ad-hoc link plays for the lifetime of the process only, and
     * replaying it after a restart asks for credentials again instead of persisting them.
     */
    fun sanitizeForTransport(uri: Uri): Uri {
        if (!isNetworkUri(uri)) return uri
        val userInfo = uri.userInfo ?: return uri
        if (userInfo.isBlank()) return uri
        val connection = adHocTargetOf(uri)?.connection ?: return uri
        val sessionId = UUID.randomUUID().toString()
        adHocSessions[sessionId] = connection
        val authority = if (uri.port > 0) "${uri.host}:${uri.port}" else uri.host.orEmpty()
        return uri.buildUpon()
            .encodedAuthority(authority)
            .appendQueryParameter(SESSION_ID_PARAM, sessionId)
            .build()
    }

    /** Credentials for sanitized ad-hoc URIs. Process lifetime only; never persisted. */
    private val adHocSessions: MutableMap<String, NetworkConnection> = Collections.synchronizedMap(
        object : LinkedHashMap<String, NetworkConnection>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, NetworkConnection>): Boolean =
                size > MAX_AD_HOC_SESSIONS
        },
    )

    private const val MAX_AD_HOC_SESSIONS = 32

    /** Saved connections are row ids, which Room starts at 1, so 0 can only be an ad-hoc one. */
    private const val AD_HOC_ID = 0L
}
