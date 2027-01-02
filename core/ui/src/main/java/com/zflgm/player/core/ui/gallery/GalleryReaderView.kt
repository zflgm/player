package com.zflgm.player.core.ui.gallery

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.decode.BlackholeDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Size
import com.zflgm.player.core.common.image.NetworkImageForegroundKey
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.components.NextDialog
import com.zflgm.player.core.ui.designsystem.NextIcons
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LocalGalleryThumbnailFile = compositionLocalOf<(Uri) -> File?> { { null } }

/**
 * Full-screen continuous image reader shared by the playlist viewer (delete enabled) and the
 * network read-only preview (delete hidden). Callers own data loading and deletion.
 */
@Composable
fun GalleryReaderView(
    state: GalleryReaderUiState,
    onNavigateUp: () -> Unit,
    onRetry: () -> Unit,
    onDeleteImage: (GalleryImageItem) -> Unit = {},
    thumbnailFileFor: (Uri) -> File? = { null },
) {
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    val view = LocalView.current
    val context = LocalContext.current
    val window = remember(context) { context.findActivity()?.window }

    DisposableEffect(chromeVisible, window) {
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (controller != null) {
            if (chromeVisible) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        when {
            state.isLoading -> {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            state.error != null -> {
                GalleryMessage(
                    title = stringResource(R.string.failed_to_load_folder),
                    message = state.error,
                    actionLabel = stringResource(R.string.retry),
                    onAction = onRetry,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            state.images.isEmpty() -> {
                GalleryMessage(
                    title = stringResource(R.string.empty_folder),
                    message = null,
                    actionLabel = null,
                    onAction = null,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            else -> {
                CompositionLocalProvider(LocalGalleryThumbnailFile provides thumbnailFileFor) {
                    GalleryReader(
                        images = state.images,
                        startIndex = state.startIndex,
                        isDeleting = state.isDeleting,
                        canDelete = state.canDelete,
                        chromeVisible = chromeVisible,
                        onToggleChrome = { chromeVisible = !chromeVisible },
                        onNavigateUp = onNavigateUp,
                        onDeleteImage = onDeleteImage,
                    )
                }
            }
        }

        if (chromeVisible && (state.isLoading || state.error != null || state.images.isEmpty())) {
            GalleryTopBar(
                title = state.title,
                subtitle = null,
                onNavigateUp = onNavigateUp,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

@Composable
private fun GalleryReader(
    images: List<GalleryImageItem>,
    startIndex: Int,
    isDeleting: Boolean,
    canDelete: Boolean,
    chromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    onNavigateUp: () -> Unit,
    onDeleteImage: (GalleryImageItem) -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenWidthPx = remember(configuration, density) {
        with(density) { configuration.screenWidthDp.dp.roundToPx() }
    }
    val screenHeightPx = remember(configuration, density) {
        with(density) { configuration.screenHeightDp.dp.roundToPx() }
    }
    // Coil caps decoded bitmaps at 4096x4096 by default, which silently shrinks tall portraits in
    // the vertical strip and wide panoramas in the horizontal strip. Raise the cap and give the
    // continuous layouts enough room in the fill dimension for their normal aspect ratios.
    val maxReaderBitmapSidePx = remember(screenWidthPx, screenHeightPx) {
        readerMaxBitmapSidePx(screenWidthPx, screenHeightPx)
    }
    val verticalDecodeHeightPx = remember(screenHeightPx, maxReaderBitmapSidePx) {
        maxOf(screenHeightPx, maxReaderBitmapSidePx)
    }
    val horizontalDecodeWidthPx = remember(screenWidthPx, maxReaderBitmapSidePx) {
        maxOf(screenWidthPx, maxReaderBitmapSidePx)
    }
    val initialIndex = remember(images.size, startIndex) {
        normalizeGalleryIndex(startIndex, images.size)
    }
    var readingMode by rememberSaveable { mutableStateOf(DEFAULT_GALLERY_READING_MODE) }
    var currentIndex by rememberSaveable { mutableIntStateOf(initialIndex) }
    var lastPrefetchAnchor by remember { mutableIntStateOf(initialIndex) }
    var showGrid by rememberSaveable { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<GalleryImageItem?>(null) }
    val verticalListState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val horizontalListState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { images.size })
    val scope = rememberCoroutineScope()

    // The active layout follows the shared current index; switching modes, deleting an image and
    // restoring after a configuration change all keep the reader on the same place in the set.
    // "Current" is the image nearest the viewport centre, so in the horizontal strip the user can
    // always tell which photo the title and delete button refer to even when several are visible.
    LaunchedEffect(readingMode, images) {
        val target = normalizeGalleryIndex(currentIndex, images.size)
        when (readingMode) {
            GalleryReadingMode.CONTINUOUS_VERTICAL -> {
                verticalListState.scrollToItem(target)
                snapshotFlow { dominantGalleryIndex(verticalListState, images.size) }
                    .distinctUntilChanged()
                    .collect { page -> currentIndex = normalizeGalleryIndex(page, images.size) }
            }

            GalleryReadingMode.CONTINUOUS_HORIZONTAL -> {
                horizontalListState.scrollToItemCentered(target)
                snapshotFlow { dominantGalleryIndex(horizontalListState, images.size) }
                    .distinctUntilChanged()
                    .collect { page -> currentIndex = normalizeGalleryIndex(page, images.size) }
            }

            GalleryReadingMode.SINGLE -> {
                pagerState.scrollToPage(target)
                snapshotFlow { pagerState.currentPage }
                    .distinctUntilChanged()
                    .collect { page -> currentIndex = normalizeGalleryIndex(page, images.size) }
            }
        }
    }

    LaunchedEffect(
        readingMode,
        images,
        currentIndex,
        screenWidthPx,
        screenHeightPx,
        verticalDecodeHeightPx,
        horizontalDecodeWidthPx,
    ) {
        if (images.isEmpty()) return@LaunchedEffect
        val anchor = normalizeGalleryIndex(currentIndex, images.size)
        val direction = if (anchor < lastPrefetchAnchor) -1 else 1
        lastPrefetchAnchor = anchor
        val prefetchOrder = buildList {
            for (step in 1..NEIGHBOUR_PREFETCH_AHEAD) {
                val index = anchor + direction * step
                if (index in images.indices) add(index)
            }
            for (step in 1..NEIGHBOUR_PREFETCH_BEHIND) {
                val index = anchor - direction * step
                if (index in images.indices) add(index)
            }
        }.distinct()
        if (prefetchOrder.isEmpty()) return@LaunchedEffect
        // Let the visible image link first; then warm the pages ahead in scroll direction before
        // the single opposite neighbour. Two workers keep network load bounded and pick pages in
        // priority order. A new currentIndex cancels this effect/children, and the repository
        // checks coroutine cancellation between read chunks so stale prefetches stop promptly.
        delay(NEIGHBOUR_PREFETCH_DELAY_MS)
        val imageLoader = SingletonImageLoader.get(context)
        val (decodeWidthPx, decodeHeightPx) = when (readingMode) {
            GalleryReadingMode.CONTINUOUS_VERTICAL -> screenWidthPx to verticalDecodeHeightPx
            GalleryReadingMode.CONTINUOUS_HORIZONTAL -> horizontalDecodeWidthPx to screenHeightPx
            GalleryReadingMode.SINGLE -> screenWidthPx to screenHeightPx
        }
        // Only the next page is decoded into a bitmap ahead of time. Pages farther ahead are
        // downloaded into the repository's disk cache with Coil's BlackholeDecoder, so fast swipes
        // hit local bytes without keeping several full-resolution bitmaps (tens of MB each) alive.
        val queue = ArrayDeque(
            prefetchOrder.mapIndexed { position, index ->
                index to (position < NEIGHBOUR_PREFETCH_DECODE_AHEAD)
            },
        )
        coroutineScope {
            repeat(minOf(NEIGHBOUR_PREFETCH_CONCURRENCY, queue.size)) {
                launch {
                    while (true) {
                        val (index, decode) = synchronized(queue) {
                            if (queue.isEmpty()) return@launch
                            queue.removeFirst()
                        }
                        val request = galleryImageRequest(
                            context = context,
                            image = images[index],
                            widthPx = decodeWidthPx,
                            heightPx = decodeHeightPx,
                            maxBitmapSidePx = maxReaderBitmapSidePx,
                            foreground = false,
                            decode = decode,
                        )
                        try {
                            imageLoader.execute(request)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Throwable) {
                            // Prefetch failure only means the page decodes when it scrolls into view.
                        }
                    }
                }
            }
        }
    }

    fun jumpToImage(index: Int) {
        val target = normalizeGalleryIndex(index, images.size)
        currentIndex = target
        showGrid = false
        scope.launch {
            when (readingMode) {
                GalleryReadingMode.CONTINUOUS_VERTICAL -> verticalListState.scrollToItem(target)
                GalleryReadingMode.CONTINUOUS_HORIZONTAL -> horizontalListState.scrollToItemCentered(target)
                GalleryReadingMode.SINGLE -> pagerState.scrollToPage(target)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        when (readingMode) {
            GalleryReadingMode.CONTINUOUS_VERTICAL -> ContinuousGalleryReader(
                images = images,
                listState = verticalListState,
                screenWidthPx = screenWidthPx,
                decodeHeightPx = verticalDecodeHeightPx,
                maxBitmapSidePx = maxReaderBitmapSidePx,
                onToggleChrome = onToggleChrome,
            )

            GalleryReadingMode.CONTINUOUS_HORIZONTAL -> HorizontalGalleryReader(
                images = images,
                listState = horizontalListState,
                currentIndex = normalizeGalleryIndex(currentIndex, images.size),
                screenHeightPx = screenHeightPx,
                decodeWidthPx = horizontalDecodeWidthPx,
                maxBitmapSidePx = maxReaderBitmapSidePx,
                onToggleChrome = onToggleChrome,
            )

            GalleryReadingMode.SINGLE -> SingleGalleryReader(
                images = images,
                pagerState = pagerState,
                currentIndex = normalizeGalleryIndex(currentIndex, images.size),
                widthPx = screenWidthPx,
                heightPx = screenHeightPx,
                maxBitmapSidePx = maxReaderBitmapSidePx,
                onToggleChrome = onToggleChrome,
            )
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            val safeIndex = normalizeGalleryIndex(currentIndex, images.size)
            val current = images[safeIndex]
            GalleryTopBar(
                title = current.name,
                subtitle = stringResource(R.string.reader_page_counter, safeIndex + 1, images.size) +
                    " · " + stringResource(readingMode.labelRes),
                onNavigateUp = onNavigateUp,
                actions = {
                    IconButton(onClick = { showGrid = true }) {
                        Icon(
                            imageVector = NextIcons.DashBoard,
                            contentDescription = stringResource(R.string.reader_image_grid),
                            tint = Color.White,
                        )
                    }
                    IconButton(
                        onClick = {
                            readingMode = readingMode.next()
                        },
                    ) {
                        Icon(
                            imageVector = when (readingMode) {
                                GalleryReadingMode.CONTINUOUS_VERTICAL -> NextIcons.SwipeVertical
                                GalleryReadingMode.CONTINUOUS_HORIZONTAL -> NextIcons.SwipeHorizontal
                                GalleryReadingMode.SINGLE -> NextIcons.Image
                            },
                            contentDescription = stringResource(R.string.reader_mode_switch),
                            tint = Color.White,
                        )
                    }
                    if (canDelete) {
                        IconButton(
                            onClick = { deleteTarget = current },
                            enabled = !isDeleting,
                        ) {
                            Icon(
                                imageVector = NextIcons.Delete,
                                contentDescription = stringResource(R.string.delete),
                                tint = if (isDeleting) Color.White.copy(alpha = 0.38f) else Color.White,
                            )
                        }
                    }
                },
            )
        }
    }

    if (showGrid) {
        GalleryImageGridSheet(
            title = stringResource(R.string.reader_all_images),
            images = images,
            currentIndex = currentIndex,
            onDismiss = { showGrid = false },
            onJumpToImage = ::jumpToImage,
        )
    }

    if (canDelete) {
        deleteTarget?.let { image ->
            DeleteImageDialog(
                image = image,
                onDismiss = { deleteTarget = null },
                onConfirm = {
                    deleteTarget = null
                    onDeleteImage(image)
                },
            )
        }
    }
}

@Composable
private fun ContinuousGalleryReader(
    images: List<GalleryImageItem>,
    listState: LazyListState,
    screenWidthPx: Int,
    decodeHeightPx: Int,
    maxBitmapSidePx: Int,
    onToggleChrome: () -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onToggleChrome() })
            },
        verticalArrangement = Arrangement.spacedBy(CONTINUOUS_IMAGE_GAP),
    ) {
        items(count = images.size, key = { index -> images[index].path }) { index ->
            ContinuousGalleryImage(
                image = images[index],
                widthPx = screenWidthPx,
                heightPx = decodeHeightPx,
                maxBitmapSidePx = maxBitmapSidePx,
            )
        }
    }
}

@Composable
private fun ContinuousGalleryImage(
    image: GalleryImageItem,
    widthPx: Int,
    heightPx: Int,
    maxBitmapSidePx: Int,
) {
    val context = LocalContext.current
    var aspectRatio by remember(image.uri) { mutableFloatStateOf(0f) }
    var retryKey by remember(image.uri) { mutableIntStateOf(0) }
    var imageState by remember(image.uri) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val request = remember(context, image.uri, retryKey, widthPx, heightPx, maxBitmapSidePx) {
        galleryImageRequest(context, image, widthPx, heightPx, maxBitmapSidePx)
    }
    val thumbnailFile = rememberGalleryThumbnailFile(image.uri)
    val placeholderRequest = remember(context, thumbnailFile, widthPx, heightPx) {
        thumbnailFile?.let { galleryPlaceholderRequest(context, it, widthPx, heightPx) }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (aspectRatio > 0f) {
                    Modifier.aspectRatio(aspectRatio)
                } else {
                    Modifier.height(CONTINUOUS_IMAGE_PLACEHOLDER_HEIGHT)
                },
            )
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            contentDescription = image.name,
            contentScale = ContentScale.FillWidth,
            onState = { state ->
                imageState = state
                if (state is AsyncImagePainter.State.Success) {
                    val intrinsic = state.painter.intrinsicSize
                    if (intrinsic.width > 0f && intrinsic.height > 0f) {
                        aspectRatio = intrinsic.width / intrinsic.height
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        when (imageState) {
            is AsyncImagePainter.State.Empty, is AsyncImagePainter.State.Loading -> {
                if (placeholderRequest != null) {
                    GalleryThumbnailPlaceholder(
                        request = placeholderRequest,
                        contentScale = ContentScale.FillWidth,
                        onAspectRatio = { ratio -> aspectRatio = ratio },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CircularProgressIndicator(color = Color.White)
                }
            }

            is AsyncImagePainter.State.Error -> {
                ImageLoadError(
                    image = image,
                    onRetry = {
                        imageState = AsyncImagePainter.State.Empty
                        retryKey++
                    },
                )
            }

            is AsyncImagePainter.State.Success -> Unit
        }
    }
}

@Composable
private fun HorizontalGalleryReader(
    images: List<GalleryImageItem>,
    listState: LazyListState,
    currentIndex: Int,
    screenHeightPx: Int,
    decodeWidthPx: Int,
    maxBitmapSidePx: Int,
    onToggleChrome: () -> Unit,
) {
    LazyRow(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onToggleChrome() })
            },
        horizontalArrangement = Arrangement.spacedBy(CONTINUOUS_IMAGE_GAP),
    ) {
        items(count = images.size, key = { index -> images[index].path }) { index ->
            HorizontalGalleryImage(
                image = images[index],
                isCurrent = index == currentIndex,
                heightPx = screenHeightPx,
                widthPx = decodeWidthPx,
                maxBitmapSidePx = maxBitmapSidePx,
            )
        }
    }
}

@Composable
private fun HorizontalGalleryImage(
    image: GalleryImageItem,
    isCurrent: Boolean,
    heightPx: Int,
    widthPx: Int,
    maxBitmapSidePx: Int,
) {
    val context = LocalContext.current
    var aspectRatio by remember(image.uri) { mutableFloatStateOf(0f) }
    var retryKey by remember(image.uri) { mutableIntStateOf(0) }
    var imageState by remember(image.uri) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val request = remember(context, image.uri, retryKey, widthPx, heightPx, maxBitmapSidePx) {
        galleryImageRequest(context, image, widthPx, heightPx, maxBitmapSidePx)
    }
    val thumbnailFile = rememberGalleryThumbnailFile(image.uri)
    val placeholderRequest = remember(context, thumbnailFile, widthPx, heightPx) {
        thumbnailFile?.let { galleryPlaceholderRequest(context, it, widthPx, heightPx) }
    }

    Box(
        modifier = Modifier
            .fillMaxHeight()
            .then(
                if (aspectRatio > 0f) {
                    Modifier.aspectRatio(aspectRatio)
                } else {
                    Modifier.width(HORIZONTAL_IMAGE_PLACEHOLDER_WIDTH)
                },
            )
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            contentDescription = image.name,
            contentScale = ContentScale.Fit,
            onState = { state ->
                imageState = state
                if (state is AsyncImagePainter.State.Success) {
                    val intrinsic = state.painter.intrinsicSize
                    if (intrinsic.width > 0f && intrinsic.height > 0f) {
                        aspectRatio = intrinsic.width / intrinsic.height
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        when (imageState) {
            is AsyncImagePainter.State.Empty, is AsyncImagePainter.State.Loading -> {
                if (placeholderRequest != null) {
                    GalleryThumbnailPlaceholder(
                        request = placeholderRequest,
                        contentScale = ContentScale.Fit,
                        onAspectRatio = { ratio -> aspectRatio = ratio },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CircularProgressIndicator(color = Color.White)
                }
            }

            is AsyncImagePainter.State.Error -> {
                ImageLoadError(
                    image = image,
                    onRetry = {
                        imageState = AsyncImagePainter.State.Empty
                        retryKey++
                    },
                )
            }

            is AsyncImagePainter.State.Success -> Unit
        }

        // Continuous horizontal shows several photos at once; outline the centred photo so the
        // title, counter and delete action all clearly point to the same picture.
        if (isCurrent) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(CURRENT_IMAGE_BORDER, ReaderAccent),
            )
        }
    }
}

@Composable
private fun SingleGalleryReader(
    images: List<GalleryImageItem>,
    pagerState: PagerState,
    currentIndex: Int,
    widthPx: Int,
    heightPx: Int,
    maxBitmapSidePx: Int,
    onToggleChrome: () -> Unit,
) {
    var currentPageZoomed by remember { mutableStateOf(false) }
    // Moving to another photo (swipe, grid jump, deletion) always starts unzoomed, so the next page
    // can be swiped normally.
    LaunchedEffect(currentIndex) { currentPageZoomed = false }
    HorizontalPager(
        state = pagerState,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        userScrollEnabled = !currentPageZoomed,
    ) { page ->
        val image = images.getOrNull(page) ?: return@HorizontalPager
        SingleGalleryImage(
            image = image,
            widthPx = widthPx,
            heightPx = heightPx,
            maxBitmapSidePx = maxBitmapSidePx,
            isCurrentPage = page == pagerState.currentPage,
            onToggleChrome = onToggleChrome,
            onZoomChanged = { zoomed ->
                if (page == pagerState.currentPage) currentPageZoomed = zoomed
            },
        )
    }
}

@Composable
private fun SingleGalleryImage(
    image: GalleryImageItem,
    widthPx: Int,
    heightPx: Int,
    maxBitmapSidePx: Int,
    isCurrentPage: Boolean,
    onToggleChrome: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var aspectRatio by remember(image.uri) { mutableFloatStateOf(0f) }
    var retryKey by remember(image.uri) { mutableIntStateOf(0) }
    var imageState by remember(image.uri) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    var scale by remember(image.uri) { mutableFloatStateOf(1f) }
    var offset by remember(image.uri) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val request = remember(context, image.uri, retryKey, widthPx, heightPx, maxBitmapSidePx) {
        galleryImageRequest(context, image, widthPx, heightPx, maxBitmapSidePx)
    }
    val thumbnailFile = rememberGalleryThumbnailFile(image.uri)
    val placeholderRequest = remember(context, thumbnailFile, widthPx, heightPx) {
        thumbnailFile?.let { galleryPlaceholderRequest(context, it, widthPx, heightPx) }
    }
    val zoomed = scale > SINGLE_ZOOM_RESET_THRESHOLD

    LaunchedEffect(zoomed) { onZoomChanged(zoomed) }
    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it }
            .pointerInput(image.uri) {
                detectTapGestures(
                    onTap = { onToggleChrome() },
                    onDoubleTap = { tap ->
                        if (scale > SINGLE_ZOOM_RESET_THRESHOLD) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val newScale = SINGLE_DOUBLE_TAP_SCALE
                            val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
                            val fromCenter = tap - center
                            scale = newScale
                            offset = clampSingleImageOffset(
                                offset = fromCenter * (1f - newScale),
                                scale = newScale,
                                containerSize = containerSize,
                                imageAspectRatio = aspectRatio,
                            )
                        }
                    },
                )
            }
            .pointerInput(zoomed, containerSize, aspectRatio) {
                if (zoomed) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offset = clampSingleImageOffset(
                            offset = offset + dragAmount,
                            scale = scale,
                            containerSize = containerSize,
                            imageAspectRatio = aspectRatio,
                        )
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            contentDescription = image.name,
            contentScale = ContentScale.Fit,
            onState = { state ->
                imageState = state
                if (state is AsyncImagePainter.State.Success) {
                    val intrinsic = state.painter.intrinsicSize
                    if (intrinsic.width > 0f && intrinsic.height > 0f) {
                        aspectRatio = intrinsic.width / intrinsic.height
                    }
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )

        when (imageState) {
            is AsyncImagePainter.State.Empty, is AsyncImagePainter.State.Loading -> {
                if (placeholderRequest != null) {
                    GalleryThumbnailPlaceholder(
                        request = placeholderRequest,
                        contentScale = ContentScale.Fit,
                        onAspectRatio = { ratio -> aspectRatio = ratio },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            },
                    )
                } else {
                    CircularProgressIndicator(color = Color.White)
                }
            }

            is AsyncImagePainter.State.Error -> {
                ImageLoadError(
                    image = image,
                    onRetry = {
                        imageState = AsyncImagePainter.State.Empty
                        retryKey++
                    },
                )
            }

            is AsyncImagePainter.State.Success -> Unit
        }
    }
}

/** Keeps a zoomed single photo inside its own painted bounds instead of drifting into empty space. */
private fun clampSingleImageOffset(
    offset: Offset,
    scale: Float,
    containerSize: IntSize,
    imageAspectRatio: Float,
): Offset {
    if (scale <= 1f || containerSize.width <= 0 || containerSize.height <= 0) return Offset.Zero
    val containerWidth = containerSize.width.toFloat()
    val containerHeight = containerSize.height.toFloat()
    val contentWidth: Float
    val contentHeight: Float
    if (imageAspectRatio > 0f) {
        val containerRatio = containerWidth / containerHeight
        if (imageAspectRatio > containerRatio) {
            contentWidth = containerWidth
            contentHeight = containerWidth / imageAspectRatio
        } else {
            contentHeight = containerHeight
            contentWidth = containerHeight * imageAspectRatio
        }
    } else {
        contentWidth = containerWidth
        contentHeight = containerHeight
    }
    val maxX = ((contentWidth * scale - containerWidth) / 2f).coerceAtLeast(0f)
    val maxY = ((contentHeight * scale - containerHeight) / 2f).coerceAtLeast(0f)
    return Offset(
        x = offset.x.coerceIn(-maxX, maxX),
        y = offset.y.coerceIn(-maxY, maxY),
    )
}

@Composable
private fun DeleteImageDialog(
    image: GalleryImageItem,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val context = LocalContext.current
    val previewRequest = remember(context, image.uri) {
        ImageRequest.Builder(context)
            .data(image.uri)
            .size(GRID_THUMBNAIL_SIZE_PX, GRID_THUMBNAIL_SIZE_PX)
            .build()
    }
    NextDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reader_delete_image_title)) },
        content = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ReaderThumbnailSurface),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = previewRequest,
                        contentDescription = image.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.reader_delete_image_message, image.name),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun GalleryTopBar(
    title: String,
    subtitle: String?,
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent),
                ),
            )
            .statusBarsPadding()
            .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onNavigateUp) {
            Icon(
                imageVector = NextIcons.ArrowBack,
                contentDescription = stringResource(R.string.navigate_up),
                tint = Color.White,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

@Composable
private fun ImageLoadError(
    image: GalleryImageItem,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.image_load_failed),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = image.name,
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(12.dp))
        Button(onClick = onRetry) {
            Text(stringResource(R.string.retry))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryImageGridSheet(
    title: String,
    images: List<GalleryImageItem>,
    currentIndex: Int,
    onDismiss: () -> Unit,
    onJumpToImage: (Int) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val sheetHeight = (configuration.screenHeightDp * READER_GRID_SHEET_HEIGHT_FRACTION).dp
    val sheetWidth = (configuration.screenWidthDp * READER_GRID_SHEET_WIDTH_FRACTION).dp
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val safeCurrent = normalizeGalleryIndex(currentIndex, images.size)
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = (safeCurrent - 2).coerceAtLeast(0),
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = sheetWidth,
        containerColor = ReaderSheetSurface,
        contentColor = Color.White,
        dragHandle = null,
        scrimColor = Color.Black.copy(alpha = 0.58f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(sheetHeight),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.reader_page_counter, safeCurrent + 1, images.size),
                    color = Color.White.copy(alpha = 0.62f),
                    style = MaterialTheme.typography.labelMedium,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = NextIcons.Close,
                        contentDescription = stringResource(R.string.reader_close),
                        tint = Color.White,
                    )
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 104.dp),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(count = images.size, key = { index -> images[index].path }) { index ->
                    GalleryGridThumbnail(
                        image = images[index],
                        isCurrent = index == safeCurrent,
                        onClick = { onJumpToImage(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryGridThumbnail(
    image: GalleryImageItem,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(12.dp)
    val request = remember(context, image.uri) {
        ImageRequest.Builder(context)
            .data(image.uri)
            .size(GRID_THUMBNAIL_SIZE_PX, GRID_THUMBNAIL_SIZE_PX)
            .build()
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(shape)
            .background(ReaderThumbnailSurface)
            .then(
                if (isCurrent) {
                    Modifier.border(GRID_CURRENT_BORDER, ReaderAccent, shape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = NextIcons.Image,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.28f),
            modifier = Modifier.size(26.dp),
        )
        AsyncImage(
            model = request,
            contentDescription = image.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun GalleryMessage(
    title: String,
    message: String?,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        if (message != null) {
            Spacer(Modifier.size(4.dp))
            Text(
                text = message,
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.size(16.dp))
            Button(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

private fun dominantGalleryIndex(state: LazyListState, count: Int): Int {
    if (count <= 0) return 0
    val layoutInfo = state.layoutInfo
    val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
    val best = layoutInfo.visibleItemsInfo
        .filter { it.index in 0 until count }
        .minByOrNull { item ->
            abs((item.offset + item.size / 2f) - viewportCenter)
        }
    return best?.index ?: normalizeGalleryIndex(state.firstVisibleItemIndex, count)
}

private suspend fun LazyListState.scrollToItemCentered(index: Int) {
    scrollToItem(index)
    val layoutInfo = layoutInfo
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
    val itemCenter = item.offset + item.size / 2f
    val delta = (itemCenter - viewportCenter).roundToInt()
    if (delta != 0) scrollBy(delta.toFloat())
}

@Composable
private fun rememberGalleryThumbnailFile(uri: Uri): File? {
    val provider = LocalGalleryThumbnailFile.current
    val file by produceState<File?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) { provider(uri) }
    }
    return file
}

@Composable
private fun GalleryThumbnailPlaceholder(
    request: ImageRequest,
    contentScale: ContentScale,
    onAspectRatio: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = contentScale,
        onState = { state ->
            if (state is AsyncImagePainter.State.Success) {
                val intrinsic = state.painter.intrinsicSize
                if (intrinsic.width > 0f && intrinsic.height > 0f) {
                    onAspectRatio(intrinsic.width / intrinsic.height)
                }
            }
        },
        modifier = modifier,
    )
}

private fun galleryPlaceholderRequest(
    context: Context,
    thumbnailFile: File,
    widthPx: Int,
    heightPx: Int,
): ImageRequest = ImageRequest.Builder(context)
    .data(thumbnailFile)
    .size(widthPx, heightPx)
    // Keep the small cached preview out of the full-screen original's memory-cache entry.
    .memoryCacheKey("reader-placeholder:${thumbnailFile.absolutePath}")
    .diskCachePolicy(CachePolicy.DISABLED)
    .precision(Precision.INEXACT)
    .build()

private fun galleryImageRequest(
    context: Context,
    image: GalleryImageItem,
    widthPx: Int,
    heightPx: Int,
    maxBitmapSidePx: Int,
    foreground: Boolean = true,
    decode: Boolean = true,
): ImageRequest = ImageRequest.Builder(context)
    .apply { extras.set(NetworkImageForegroundKey, foreground) }
    .data(image.uri)
    .size(widthPx, heightPx)
    .memoryCacheKey(readerMemoryCacheKey(image.uri.toString(), widthPx, heightPx, maxBitmapSidePx))
    // The network fetcher already keeps original bytes in its own cache; bypass Coil's URI-keyed
    // disk cache so a previously fetched thumbnail can never be decoded for the reader.
    .diskCachePolicy(CachePolicy.DISABLED)
    // Do not upscale a smaller source into a huge bitmap; the GPU can scale it for display while
    // keeping memory use low.
    .precision(Precision.INEXACT)
    .maxBitmapSize(Size(maxBitmapSidePx, maxBitmapSidePx))
    .apply {
        if (!decode) {
            memoryCachePolicy(CachePolicy.DISABLED)
            decoderFactory(BlackholeDecoder.Factory())
        }
    }
    .build()

private val GalleryReadingMode.labelRes: Int
    get() = when (this) {
        GalleryReadingMode.CONTINUOUS_VERTICAL -> R.string.reader_mode_continuous
        GalleryReadingMode.CONTINUOUS_HORIZONTAL -> R.string.reader_mode_horizontal
        GalleryReadingMode.SINGLE -> R.string.reader_mode_single
    }

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val CONTINUOUS_IMAGE_GAP_DP = 15
private const val CONTINUOUS_IMAGE_PLACEHOLDER_HEIGHT_DP = 320
private const val HORIZONTAL_IMAGE_PLACEHOLDER_WIDTH_DP = 320
private const val SINGLE_DOUBLE_TAP_SCALE = 2.5f
private const val SINGLE_ZOOM_RESET_THRESHOLD = 1.001f
private const val NEIGHBOUR_PREFETCH_DELAY_MS = 150L
private const val NEIGHBOUR_PREFETCH_AHEAD = 3
private const val NEIGHBOUR_PREFETCH_BEHIND = 1
private const val NEIGHBOUR_PREFETCH_DECODE_AHEAD = 1
private const val NEIGHBOUR_PREFETCH_CONCURRENCY = 2
private const val READER_GRID_SHEET_HEIGHT_FRACTION = 0.72f
private const val READER_GRID_SHEET_WIDTH_FRACTION = 0.9f
private const val GRID_THUMBNAIL_SIZE_PX = 320
private const val GRID_CURRENT_BORDER_WIDTH = 2
private val CONTINUOUS_IMAGE_GAP = CONTINUOUS_IMAGE_GAP_DP.dp
private val CONTINUOUS_IMAGE_PLACEHOLDER_HEIGHT = CONTINUOUS_IMAGE_PLACEHOLDER_HEIGHT_DP.dp
private val HORIZONTAL_IMAGE_PLACEHOLDER_WIDTH = HORIZONTAL_IMAGE_PLACEHOLDER_WIDTH_DP.dp
private val GRID_CURRENT_BORDER = GRID_CURRENT_BORDER_WIDTH.dp
private val CURRENT_IMAGE_BORDER = GRID_CURRENT_BORDER_WIDTH.dp
private val ReaderSheetSurface = Color(0xFF0F141C)
private val ReaderThumbnailSurface = Color(0xFF1B2230)
private val ReaderAccent = Color(0xFF8AB4FF)
