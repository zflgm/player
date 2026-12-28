package com.zflgm.player.core.media.network.datasource

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class VideoCacheTest {

    /** A deterministic stand-in for a NAS stream that counts how many bytes it had to serve. */
    private class CountingNetworkDataSource(
        private val uri: android.net.Uri = android.net.Uri.parse("smb://nas/Media/Episode.mp4?cid=2"),
    ) : BaseDataSource(true) {
        var bytesServed = 0
            private set

        private var position = 0L
        private var remaining = 0L

        override fun open(dataSpec: DataSpec): Long {
            position = dataSpec.position
            remaining = SIZE - dataSpec.position
            transferStarted(dataSpec)
            return remaining
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            val count = minOf(length.toLong(), remaining).toInt()
            repeat(count) { i -> buffer[offset + i] = ((position + i) % 251).toByte() }
            position += count
            remaining -= count
            bytesServed += count
            bytesTransferred(count)
            return count
        }

        override fun getUri() = uri

        override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()

        override fun close() = Unit

        private companion object {
            const val SIZE = 64L * 1024
        }
    }

    private fun cacheChunk(videoCache: VideoCache, key: String) {
        val uri = android.net.Uri.parse(key)
        val upstream = CountingNetworkDataSource(uri)
        val factory = CacheDataSource.Factory()
            .setCache(videoCache.asCache())
            .setUpstreamDataSourceFactory(DataSource.Factory { upstream })
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setCacheKeyFactory(CacheKeyFactory { it.uri.toString() })
        val source = factory.createDataSource()
        try {
            source.open(DataSpec(uri))
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (total < buffer.size) {
                val read = source.read(buffer, total, buffer.size - total)
                if (read == C.RESULT_END_OF_INPUT) break
                total += read
            }
        } finally {
            source.close()
        }
    }

    @Test
    fun `a second play of the same range is served from disk without hitting the server`() {
        val videoCache = VideoCache(RuntimeEnvironment.getApplication())
        val upstream = CountingNetworkDataSource()
        val factory = CacheDataSource.Factory()
            .setCache(videoCache.asCache())
            .setUpstreamDataSourceFactory(DataSource.Factory { upstream })
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setCacheKeyFactory(CacheKeyFactory { it.uri.toString() })

        val dataSpec = DataSpec(android.net.Uri.parse("smb://nas/Media/Episode.mp4?cid=2"))
        val source = factory.createDataSource()
        try {
            source.open(dataSpec)
            val buffer = ByteArray(32 * 1024)
            var total = 0
            while (total < buffer.size) {
                val read = source.read(buffer, total, buffer.size - total)
                if (read == C.RESULT_END_OF_INPUT) break
                total += read
            }
        } finally {
            source.close()
        }
        val firstPlayBytes = upstream.bytesServed
        val cachedAfterFirst = videoCache.cachedBytes()

        assertTrue("first play must write to the cache", cachedAfterFirst > 0)
        assertEquals(32 * 1024, firstPlayBytes)

        val replay = factory.createDataSource()
        try {
            replay.open(dataSpec)
            val buffer = ByteArray(32 * 1024)
            var total = 0
            while (total < buffer.size) {
                val read = replay.read(buffer, total, buffer.size - total)
                if (read == C.RESULT_END_OF_INPUT) break
                total += read
            }
        } finally {
            replay.close()
        }

        assertEquals("second play must not read the NAS again", firstPlayBytes, upstream.bytesServed)

        videoCache.clear()
        assertEquals(0L, videoCache.cachedBytes())
        videoCache.release()
    }

    /** Deleting one connection must reclaim its chunks without touching another connection's. */
    @Test
    fun `removing a connection drops only its own cached chunks`() {
        val videoCache = VideoCache(RuntimeEnvironment.getApplication())
        cacheChunk(videoCache, "smb://nas/Media/A.mp4?cid=2")
        cacheChunk(videoCache, "smb://nas/Media/B.mp4?cid=3")

        videoCache.removeConnection(2)

        val remaining = videoCache.asCache().getKeys()
        assertTrue("cid=3 must survive", remaining.contains("smb://nas/Media/B.mp4?cid=3"))
        assertTrue("cid=2 must be gone", remaining.none { it.contains("cid=2") })
        videoCache.release()
    }

    @Test
    fun `low storage is recognised and unknown readings are ignored`() {
        assertTrue(VideoCache.isStorageLow(100L * 1024 * 1024))
        assertTrue(!VideoCache.isStorageLow(2L * 1024 * 1024 * 1024))
        assertTrue("0 means the reading failed, not that the disk is full", !VideoCache.isStorageLow(0L))
    }
}
