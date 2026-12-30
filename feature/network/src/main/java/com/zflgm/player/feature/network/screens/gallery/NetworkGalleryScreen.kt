package com.zflgm.player.feature.network.screens.gallery

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.designsystem.NextIcons

@Composable
fun NetworkGalleryScreen(
    viewModel: NetworkGalleryViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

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
                NetworkGalleryPager(
                    images = state.images,
                    startIndex = state.startIndex,
                    chromeVisible = chromeVisible,
                    onToggleChrome = { chromeVisible = !chromeVisible },
                    onNavigateUp = { onAction(NetworkGalleryAction.NavigateUp) },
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
private fun NetworkGalleryPager(
    images: List<NetworkGalleryImage>,
    startIndex: Int,
    chromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    onNavigateUp: () -> Unit,
) {
    val pagerState = rememberPagerState(
        initialPage = startIndex.coerceIn(0, images.lastIndex),
        pageCount = { images.size },
    )
    var zoomedPage by remember { mutableIntStateOf(-1) }

    LaunchedEffect(images, startIndex) {
        if (images.isNotEmpty() && pagerState.currentPage != startIndex.coerceIn(0, images.lastIndex)) {
            pagerState.scrollToPage(startIndex.coerceIn(0, images.lastIndex))
        }
    }
    LaunchedEffect(pagerState.currentPage) {
        if (zoomedPage != -1 && zoomedPage != pagerState.currentPage) zoomedPage = -1
    }

    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
            userScrollEnabled = zoomedPage != pagerState.currentPage,
        ) { page ->
            ZoomableGalleryImage(
                image = images[page],
                onTap = onToggleChrome,
                onZoomChanged = { zoomed ->
                    zoomedPage = when {
                        zoomed -> page
                        zoomedPage == page -> -1
                        else -> zoomedPage
                    }
                },
            )
        }

        if (chromeVisible) {
            val current = images[pagerState.currentPage.coerceIn(0, images.lastIndex)]
            GalleryTopBar(
                title = current.name,
                subtitle = "${pagerState.currentPage + 1} / ${images.size}",
                onNavigateUp = onNavigateUp,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

@Composable
private fun GalleryTopBar(
    title: String,
    subtitle: String?,
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.5f))
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 4.dp),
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
                )
            }
        }
    }
}

@Composable
private fun ZoomableGalleryImage(
    image: NetworkGalleryImage,
    onTap: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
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

    var scale by remember(image.uri) { mutableFloatStateOf(1f) }
    var offset by remember(image.uri) { mutableStateOf(Offset.Zero) }
    var containerSize by remember(image.uri) { mutableStateOf(IntSize.Zero) }
    var retryKey by remember(image.uri) { mutableIntStateOf(0) }
    var imageState by remember(image.uri) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }

    val request = remember(image.uri, retryKey, screenWidthPx, screenHeightPx) {
        ImageRequest.Builder(context)
            .data(image.uri)
            .size(screenWidthPx, screenHeightPx)
            .build()
    }
    val transformableState = rememberTransformableState { zoomChange, panChange, _ ->
        val newScale = (scale * zoomChange).coerceIn(1f, MAX_ZOOM)
        val maxX = (containerSize.width * (newScale - 1f)) / 2f
        val maxY = (containerSize.height * (newScale - 1f)) / 2f
        val newOffset = if (newScale <= 1f) {
            Offset.Zero
        } else {
            Offset(
                x = (offset.x + panChange.x).coerceIn(-maxX, maxX),
                y = (offset.y + panChange.y).coerceIn(-maxY, maxY),
            )
        }
        scale = newScale
        offset = newOffset
        onZoomChanged(newScale > 1.01f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            contentDescription = image.name,
            contentScale = ContentScale.Fit,
            onState = { imageState = it },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(image.uri) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = {
                            val newScale = if (scale > 1.01f) 1f else DOUBLE_TAP_ZOOM
                            scale = newScale
                            offset = Offset.Zero
                            onZoomChanged(newScale > 1.01f)
                        },
                    )
                }
                .transformable(
                    state = transformableState,
                    canPan = { scale > 1.01f },
                    lockRotationOnZoomPan = true,
                )
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )

        when (imageState) {
            is AsyncImagePainter.State.Empty, is AsyncImagePainter.State.Loading -> {
                CircularProgressIndicator(color = Color.White)
            }

            is AsyncImagePainter.State.Error -> {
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
                    Button(onClick = { retryKey++ }) {
                        Text(stringResource(R.string.retry))
                    }
                }
            }

            is AsyncImagePainter.State.Success -> Unit
        }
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val MAX_ZOOM = 6f
private const val DOUBLE_TAP_ZOOM = 2.5f
