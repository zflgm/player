package com.zflgm.player.feature.network.screens.gallery

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.components.NextDialog
import com.zflgm.player.core.ui.designsystem.NextIcons
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun NetworkGalleryScreen(
    viewModel: NetworkGalleryViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message = when (event) {
                is NetworkGalleryEvent.ImageDeleted ->
                    context.getString(R.string.reader_image_deleted, event.name)

                is NetworkGalleryEvent.DeleteFailed -> event.reason?.let { reason ->
                    context.getString(R.string.reader_delete_failed_reason, reason)
                } ?: context.getString(R.string.reader_delete_failed)
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    NetworkGalleryScreenContent(
        state = state,
        onAction = viewModel::onAction,
    )
}

@Composable
internal fun NetworkGalleryScreenContent(
    state: NetworkGalleryUiState,
    onAction: (NetworkGalleryAction) -> Unit,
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
                    onAction = { onAction(NetworkGalleryAction.Retry) },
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
                GalleryReader(
                    images = state.images,
                    startIndex = state.startIndex,
                    isDeleting = state.isDeleting,
                    chromeVisible = chromeVisible,
                    onToggleChrome = { chromeVisible = !chromeVisible },
                    onNavigateUp = { onAction(NetworkGalleryAction.NavigateUp) },
                    onDeleteImage = { image -> onAction(NetworkGalleryAction.Delete(image)) },
                )
            }
        }

        if (chromeVisible && (state.isLoading || state.error != null || state.images.isEmpty())) {
            GalleryTopBar(
                title = state.title,
                subtitle = null,
                onNavigateUp = { onAction(NetworkGalleryAction.NavigateUp) },
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

@Composable
private fun GalleryReader(
    images: List<NetworkGalleryImage>,
    startIndex: Int,
    isDeleting: Boolean,
    chromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    onNavigateUp: () -> Unit,
    onDeleteImage: (NetworkGalleryImage) -> Unit,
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
    val verticalDecodeHeightPx = remember(screenWidthPx, screenHeightPx) {
        maxOf(screenHeightPx, (screenWidthPx * CONTINUOUS_DECODE_HEIGHT_FACTOR).roundToInt())
    }
    val horizontalDecodeWidthPx = remember(screenWidthPx, screenHeightPx) {
        maxOf(screenWidthPx, (screenHeightPx * CONTINUOUS_DECODE_WIDTH_FACTOR).roundToInt())
    }
    val initialIndex = remember(images.size, startIndex) {
        normalizeGalleryIndex(startIndex, images.size)
    }
    var readingMode by rememberSaveable { mutableStateOf(GalleryReadingMode.CONTINUOUS_VERTICAL) }
    var currentIndex by rememberSaveable { mutableIntStateOf(initialIndex) }
    var showGrid by rememberSaveable { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<NetworkGalleryImage?>(null) }
    val verticalListState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val horizontalListState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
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
        val neighbours = listOf(currentIndex + 1, currentIndex - 1).filter { it in images.indices }
        if (neighbours.isEmpty()) return@LaunchedEffect
        // Let the visible image get the link first; then warm the next one before the previous.
        delay(NEIGHBOUR_PREFETCH_DELAY_MS)
        val imageLoader = SingletonImageLoader.get(context)
        coroutineScope {
            launch {
                neighbours.forEach { index ->
                    val request = if (readingMode == GalleryReadingMode.CONTINUOUS_VERTICAL) {
                        galleryImageRequest(
                            context = context,
                            image = images[index],
                            widthPx = screenWidthPx,
                            heightPx = verticalDecodeHeightPx,
                        )
                    } else {
                        galleryImageRequest(
                            context = context,
                            image = images[index],
                            widthPx = horizontalDecodeWidthPx,
                            heightPx = screenHeightPx,
                        )
                    }
                    try {
                        imageLoader.execute(request)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        // Prefetch failure only means the neighbour decodes when it scrolls into view.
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
                onToggleChrome = onToggleChrome,
            )

            GalleryReadingMode.CONTINUOUS_HORIZONTAL -> HorizontalGalleryReader(
                images = images,
                listState = horizontalListState,
                currentIndex = normalizeGalleryIndex(currentIndex, images.size),
                screenHeightPx = screenHeightPx,
                decodeWidthPx = horizontalDecodeWidthPx,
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
                            readingMode = readingMode.toggled()
                        },
                    ) {
                        Icon(
                            imageVector = if (readingMode == GalleryReadingMode.CONTINUOUS_VERTICAL) {
                                NextIcons.SwipeVertical
                            } else {
                                NextIcons.SwipeHorizontal
                            },
                            contentDescription = stringResource(R.string.reader_mode_switch),
                            tint = Color.White,
                        )
                    }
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

@Composable
private fun ContinuousGalleryReader(
    images: List<NetworkGalleryImage>,
    listState: LazyListState,
    screenWidthPx: Int,
    decodeHeightPx: Int,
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
            )
        }
    }
}

@Composable
private fun ContinuousGalleryImage(
    image: NetworkGalleryImage,
    widthPx: Int,
    heightPx: Int,
) {
    val context = LocalContext.current
    var aspectRatio by remember(image.uri) { mutableFloatStateOf(0f) }
    var retryKey by remember(image.uri) { mutableIntStateOf(0) }
    var imageState by remember(image.uri) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val request = remember(context, image.uri, retryKey, widthPx, heightPx) {
        galleryImageRequest(context, image, widthPx, heightPx)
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
                CircularProgressIndicator(color = Color.White)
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
    images: List<NetworkGalleryImage>,
    listState: LazyListState,
    currentIndex: Int,
    screenHeightPx: Int,
    decodeWidthPx: Int,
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
            )
        }
    }
}

@Composable
private fun HorizontalGalleryImage(
    image: NetworkGalleryImage,
    isCurrent: Boolean,
    heightPx: Int,
    widthPx: Int,
) {
    val context = LocalContext.current
    var aspectRatio by remember(image.uri) { mutableFloatStateOf(0f) }
    var retryKey by remember(image.uri) { mutableIntStateOf(0) }
    var imageState by remember(image.uri) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val request = remember(context, image.uri, retryKey, widthPx, heightPx) {
        galleryImageRequest(context, image, widthPx, heightPx)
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
                CircularProgressIndicator(color = Color.White)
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
private fun DeleteImageDialog(
    image: NetworkGalleryImage,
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
    image: NetworkGalleryImage,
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
    images: List<NetworkGalleryImage>,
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
    image: NetworkGalleryImage,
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

private fun galleryImageRequest(
    context: Context,
    image: NetworkGalleryImage,
    widthPx: Int,
    heightPx: Int,
): ImageRequest = ImageRequest.Builder(context)
    .data(image.uri)
    .size(widthPx, heightPx)
    .build()

private val GalleryReadingMode.labelRes: Int
    get() = when (this) {
        GalleryReadingMode.CONTINUOUS_VERTICAL -> R.string.reader_mode_continuous
        GalleryReadingMode.CONTINUOUS_HORIZONTAL -> R.string.reader_mode_horizontal
    }

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val CONTINUOUS_IMAGE_GAP_DP = 15
private const val CONTINUOUS_IMAGE_PLACEHOLDER_HEIGHT_DP = 320
private const val HORIZONTAL_IMAGE_PLACEHOLDER_WIDTH_DP = 320
private const val CONTINUOUS_DECODE_HEIGHT_FACTOR = 2.2f
private const val CONTINUOUS_DECODE_WIDTH_FACTOR = 2.2f
private const val NEIGHBOUR_PREFETCH_DELAY_MS = 350L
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
