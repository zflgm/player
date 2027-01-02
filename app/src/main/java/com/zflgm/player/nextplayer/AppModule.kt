package com.zflgm.player

import android.content.Context
import android.util.Log
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.request.CachePolicy
import coil3.util.DebugLogger
import com.zflgm.player.core.common.di.DispatchersModule
import com.zflgm.player.core.data.DataModule
import com.zflgm.player.core.data.repository.PreferencesRepository
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.datasource.NextDataSourceFactory
import com.zflgm.player.core.media.network.image.NetworkImageFetcher
import com.zflgm.player.core.media.network.image.NetworkImageRepository
import com.zflgm.player.core.model.ThumbnailGenerationStrategy
import com.zflgm.player.feature.network.NetworkModule
import com.zflgm.player.feature.player.PlayerModule
import com.zflgm.player.feature.player.poster.NetworkVideoPosterFetcher
import com.zflgm.player.feature.playlist.PlaylistModule
import com.zflgm.player.feature.videopicker.VideoPickerModule
import com.zflgm.player.settings.SettingsModule
import okio.FileSystem
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module(includes = [DispatchersModule::class, DataModule::class, NetworkModule::class, PlaylistModule::class, PlayerModule::class, SettingsModule::class, VideoPickerModule::class])
@ComponentScan("com.zflgm.player.feature.more")
class AppModule {

    @KoinViewModel
    fun provideMainViewModel(preferencesRepository: PreferencesRepository) = MainViewModel(preferencesRepository)

    @Single
    fun provideNetworkImageRepository(
        context: Context,
        networkSessions: NetworkSessions,
    ): NetworkImageRepository = NetworkImageRepository(
        directory = context.cacheDir.resolve("network_image_thumbs"),
        sessions = networkSessions,
        onTiming = if (BuildConfig.BUILD_TYPE == "debug" || BuildConfig.IMAGE_TIMING_ENABLED) {
            { timing -> Log.d("NetworkImageRepo", timing.toString()) }
        } else {
            null
        },
    )

    @Single
    fun provideImageLoader(
        context: Context,
        preferencesRepository: PreferencesRepository,
        nextDataSourceFactory: NextDataSourceFactory,
        networkSessions: NetworkSessions,
        imageRepository: NetworkImageRepository,
    ): ImageLoader {
        val builder = ImageLoader.Builder(context)
            .components {
                add(
                    NetworkImageFetcher.Factory(
                        repository = imageRepository,
                    ),
                )
                add(
                    NetworkVideoPosterFetcher.Factory(
                        context = context,
                        networkSessions = networkSessions,
                    ),
                )
                add(
                    VideoThumbnailDecoder.Factory(
                        thumbnailStrategy = {
                            val preferences = preferencesRepository.applicationPreferences.value
                            when (preferences.thumbnailGenerationStrategy) {
                                ThumbnailGenerationStrategy.FIRST_FRAME -> ThumbnailStrategy.FirstFrame
                                ThumbnailGenerationStrategy.FRAME_AT_PERCENTAGE -> ThumbnailStrategy.FrameAtPercentage(preferences.thumbnailFramePosition)
                                ThumbnailGenerationStrategy.HYBRID -> ThumbnailStrategy.Hybrid(preferences.thumbnailFramePosition)
                            }
                        },
                    ),
                )
            }
            .diskCachePolicy(CachePolicy.ENABLED)
            .diskCache(
                // Coil shares one cache for video thumbnails and network photos. Keep it under
                // app-private filesDir (separate from Media3's VideoCache) and cap it so a large NAS
                // photo library cannot grow this cache without bound or evict playback buffers.
                DiskCache.Builder()
                    .fileSystem(FileSystem.SYSTEM)
                    .directory(context.filesDir.resolve("thumbnails"))
                    .maxSizeBytes(512L * 1024 * 1024)
                    .build(),
            )
        if (BuildConfig.DEBUG) {
            builder.logger(DebugLogger())
        }
        return builder.build()
    }
}
