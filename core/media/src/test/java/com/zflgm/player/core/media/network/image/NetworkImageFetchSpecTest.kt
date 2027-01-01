package com.zflgm.player.core.media.network.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkImageFetchSpecTest {

    @Test
    fun `small requests keep the thumbnail buckets`() {
        assertEquals(
            NetworkImageFetchSpec.Thumbnail(512),
            NetworkImageFetchSpec.forRequestedEdge(320),
        )
        assertEquals(
            NetworkImageFetchSpec.Thumbnail(1024),
            NetworkImageFetchSpec.forRequestedEdge(1024),
        )
        assertEquals(
            NetworkImageFetchSpec.Thumbnail(2048),
            NetworkImageFetchSpec.forRequestedEdge(2048),
        )
    }

    @Test
    fun `reader sized requests keep original quality instead of collapsing to 1024`() {
        listOf(2049, 3048, 4470, 6705, 8192).forEach { edge ->
            assertTrue(
                "edge=$edge should keep original bytes",
                NetworkImageFetchSpec.forRequestedEdge(edge) is NetworkImageFetchSpec.Original,
            )
        }
    }

    @Test
    fun `unknown request size falls back to the conservative thumbnail`() {
        assertEquals(
            NetworkImageFetchSpec.Thumbnail(1024),
            NetworkImageFetchSpec.forRequestedEdge(0),
        )
    }
}
