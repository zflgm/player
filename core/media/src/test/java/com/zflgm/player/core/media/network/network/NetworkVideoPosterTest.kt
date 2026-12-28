package com.zflgm.player.core.media.network

import androidx.core.net.toUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The original network uri has to survive the poster round trip exactly, or its cache entry is lost. */
@RunWith(RobolectricTestRunner::class)
class NetworkVideoPosterTest {

    private val mediaUri = "smb://192.168.1.10/Media/TV%20Shows/ep%20%231.mkv?cid=7&fp=SHA256%3Aabc"

    @Test
    fun `media uri survives the round trip`() {
        val request = NetworkVideoPoster.requestUri(mediaUri)

        assertTrue(NetworkVideoPoster.isPosterUri(request))
        assertEquals(mediaUri, NetworkVideoPoster.mediaUriOf(request))
    }

    @Test
    fun `request uses its own scheme so it is never mistaken for media`() {
        val request = NetworkVideoPoster.requestUri(mediaUri)

        assertEquals("nextplayer-poster", request.scheme)
        assertFalse(NetworkUri.isNetworkUri(request))
    }

    @Test
    fun `a media uri is not a poster request`() {
        assertFalse(NetworkVideoPoster.isPosterUri(mediaUri.toUri()))
        assertNull(NetworkVideoPoster.mediaUriOf(mediaUri.toUri()))
    }
}
