package com.zflgm.player.core.media.network.datasource

import androidx.core.net.toUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CanonicalCacheKeyTest {

    @Test
    fun `ad hoc session id is stripped so cached bytes survive a restart`() {
        val firstLaunch = "smb://user:pass@nas/Media/Episode.mp4?sid=aaa".toUri()
        val secondLaunch = "smb://user:pass@nas/Media/Episode.mp4?sid=bbb".toUri()

        assertEquals(canonicalCacheKey(firstLaunch), canonicalCacheKey(secondLaunch))
    }

    @Test
    fun `saved connection id is kept so two shares cannot read each other's chunks`() {
        val first = "smb://nas/Media/Episode.mp4?cid=1".toUri()
        val second = "smb://nas/Media/Episode.mp4?cid=2".toUri()

        assertNotEquals(canonicalCacheKey(first), canonicalCacheKey(second))
    }

    @Test
    fun `different hosts and paths get different keys`() {
        val hostA = "smb://nas-a/Media/Episode.mp4".toUri()
        val hostB = "smb://nas-b/Media/Episode.mp4".toUri()
        val otherFile = "smb://nas-a/Media/Other.mp4".toUri()

        assertNotEquals(canonicalCacheKey(hostA), canonicalCacheKey(hostB))
        assertNotEquals(canonicalCacheKey(hostA), canonicalCacheKey(otherFile))
    }
}
