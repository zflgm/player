package com.zflgm.player.feature.player.poster

import android.graphics.BitmapFactory
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The network poster pipeline reads a local prefix file and pulls a frame out of it with the
 * platform retriever, falling back to NextLib's FFmpeg one. This runs that same pipeline on the
 * device with the local-file data source, since neither retriever exists in JVM unit tests.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class NetworkVideoPosterExtractionTest {

    @Test
    fun extractsAFrameFromAVideoFileThroughThePrefixPipeline() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sample = File(context.cacheDir, "poster_sample.mp4")
        context.assets.open("poster_sample.mp4").use { input ->
            sample.outputStream().use(input::copyTo)
        }
        try {
            val generator = NetworkVideoPosterGenerator(
                context = context,
                dataSourceFactory = DefaultDataSource.Factory(context),
            )

            val poster = generator.posterFor(sample.toUri().toString())

            assertNotNull("no poster was produced", poster)
            assertTrue("poster is empty", poster!!.length() > 0L)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(poster.path, bounds)
            assertEquals("poster width", 160, bounds.outWidth)
            assertEquals("poster height", 90, bounds.outHeight)
        } finally {
            sample.delete()
        }
    }

    /**
     * A network read stops after a prefix rather than the whole file, so a truncated prefix with
     * the header and first keyframe has to yield a frame on its own.
     */
    @Test
    fun extractsAFrameFromATruncatedPrefixOfTheVideo() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val full = context.assets.open("poster_sample.mp4").use { it.readBytes() }
        val partial = File(context.cacheDir, "poster_sample_partial.mp4")
        partial.outputStream().use { it.write(full, 0, (full.size * 3) / 4) }
        try {
            val generator = NetworkVideoPosterGenerator(
                context = context,
                dataSourceFactory = DefaultDataSource.Factory(context),
            )

            val poster = generator.posterFor(partial.toUri().toString())

            assertNotNull("no poster was produced from a prefix", poster)
            assertTrue("poster is empty", poster!!.length() > 0L)
        } finally {
            partial.delete()
        }
    }
}
