package app.farsnap.ui.gallery

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.farsnap.link.MediaKind
import app.farsnap.ui.camera.CameraTheme
import app.farsnap.ui.common.GlassColor
import app.farsnap.ui.common.GlassIconButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Long side the viewer decodes a photo to: sharp when zoomed in, without holding a 50 MP bitmap. */
private const val VIEWER_MAX_SIDE = 3072
private const val MAX_ZOOM = 6f

/**
 * One shot of this session, on either phone. On the remote [uri] is null until the full-quality file
 * has arrived (Save on remote, or fetched with `media.get` when opened here).
 */
data class GalleryShot(
    val id: Long,
    val name: String,
    val kind: String,
    val thumb: ImageBitmap? = null,
    val uri: Uri? = null,
    /** 0..1 while the full file is on its way from the camera phone. */
    val progress: Float? = null,
    /** The camera phone can't send it (deleted there) and this phone has no copy. */
    val unavailable: Boolean = false,
) {
    val video: Boolean get() = kind == MediaKind.VIDEO
    val mime: String get() = if (video) "video/mp4" else "image/jpeg"
}

/** Bottom-bar button showing the newest shot; opens the [Gallery]. */
@Composable
fun LastShotButton(shot: GalleryShot, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(GlassColor)
            .border(2.dp, Color.White, RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Open this session's shots", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val thumb = shot.thumb
        if (thumb != null) {
            Image(thumb, contentDescription = "Last shot", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Rounded.PhotoLibrary, contentDescription = "Last shot", tint = Color.White)
        }
    }
}

/**
 * Full-screen gallery of this session's shots, newest first: opens on the newest shot; swipe for older
 * ones, or the grid button for all of them. [onFetch] asks for a shot's full-quality file (remote only):
 * photos as soon as they're on screen, videos only on Play or Share since they can be big.
 */
@Composable
fun Gallery(shots: List<GalleryShot>, onClose: () -> Unit, onFetch: (GalleryShot) -> Unit = {}) {
    val ordered = shots.asReversed()
    var grid by rememberSaveable { mutableStateOf(false) }
    val pager = rememberPagerState { ordered.size }
    var zoomed by remember { mutableStateOf(false) }
    BackHandler { if (grid) grid = false else onClose() }
    LaunchedEffect(ordered.isEmpty()) { if (ordered.isEmpty()) onClose() }

    CameraTheme {
        Surface(color = Color.Black, contentColor = Color.White, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                if (grid) {
                    LazyVerticalGrid(
                        GridCells.Adaptive(104.dp),
                        Modifier.fillMaxSize().statusBarsPadding().padding(top = 64.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        itemsIndexed(ordered, key = { _, shot -> shot.id }) { index, shot ->
                            GridCell(shot, Modifier.aspectRatio(1f).clickable {
                                grid = false
                                pager.requestScrollToPage(index)
                            })
                        }
                    }
                } else if (ordered.isNotEmpty()) {
                    HorizontalPager(
                        pager,
                        key = { ordered[it].id },
                        userScrollEnabled = !zoomed,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        ShotPage(ordered[page], active = page == pager.currentPage, onFetch, onZoomed = { if (page == pager.currentPage) zoomed = it })
                    }
                }
                val current = ordered.getOrNull(pager.currentPage)
                TopBar(
                    title = if (grid) "This session · ${ordered.size}" else "${pager.currentPage + 1} of ${ordered.size}",
                    grid = grid,
                    shot = current.takeUnless { grid },
                    onClose = onClose,
                    onGrid = { grid = true },
                    onFetch = onFetch,
                )
            }
        }
    }
}

@Composable
private fun TopBar(title: String, grid: Boolean, shot: GalleryShot?, onClose: () -> Unit, onGrid: () -> Unit, onFetch: (GalleryShot) -> Unit) {
    val context = LocalContext.current
    // Share on a shot that's still on the camera phone: fetch it, then share once it's here.
    var shareWhenReady by remember(shot?.id) { mutableStateOf(false) }
    LaunchedEffect(shot?.uri, shareWhenReady) {
        if (shareWhenReady && shot?.uri != null) {
            shareWhenReady = false
            share(context, shot)
        }
    }
    Row(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.4f)).statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(Icons.Rounded.Close, "Close gallery", onClose)
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp).weight(1f))
        if (!grid) {
            GlassIconButton(Icons.Rounded.GridView, "All shots", onGrid)
            if (shot != null && !shot.unavailable) {
                Spacer(Modifier.width(8.dp))
                GlassIconButton(Icons.Rounded.Share, "Share", {
                    if (shot.uri != null) share(context, shot)
                    else {
                        shareWhenReady = true
                        if (shot.progress == null) onFetch(shot)
                    }
                })
            }
        }
    }
}

@Composable
private fun GridCell(shot: GalleryShot, modifier: Modifier) {
    Box(modifier.background(GlassColor), contentAlignment = Alignment.Center) {
        val thumb = shot.thumb
        if (thumb != null) {
            Image(thumb, contentDescription = shot.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Rounded.PhotoLibrary, contentDescription = shot.name, tint = Color.White.copy(alpha = 0.6f))
        }
        if (shot.video) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = "Video",
                tint = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ShotPage(shot: GalleryShot, active: Boolean, onFetch: (GalleryShot) -> Unit, onZoomed: (Boolean) -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(shot.id, active) {
        if (active && !shot.video && shot.uri == null && shot.progress == null && !shot.unavailable) onFetch(shot)
    }
    val full by produceState<ImageBitmap?>(null, shot.uri) {
        val uri = shot.uri
        value = if (uri == null || shot.video) null
        else withContext(Dispatchers.IO) { MediaImages.photo(context, uri, VIEWER_MAX_SIDE)?.asImageBitmap() }
    }
    var playWhenReady by remember(shot.id) { mutableStateOf(false) }
    LaunchedEffect(shot.uri, playWhenReady) {
        if (playWhenReady && shot.uri != null) {
            playWhenReady = false
            play(context, shot)
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val image = full ?: shot.thumb
        if (image != null) ZoomableImage(image, shot.name, zoomable = full != null, onZoomed)
        val progress = shot.progress
        when {
            progress != null -> Loading(progress)
            shot.unavailable -> Note(Icons.Rounded.CloudOff, "Not on the camera phone anymore")
            shot.video -> Surface(
                onClick = {
                    if (shot.uri != null) play(context, shot)
                    else {
                        playWhenReady = true
                        onFetch(shot)
                    }
                },
                shape = CircleShape,
                color = GlassColor,
                contentColor = Color.White,
                modifier = Modifier.size(72.dp),
            ) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.PlayArrow, "Play video", Modifier.size(40.dp)) }
            }
        }
    }
}

/** Full-quality file on its way from the camera phone; a spinner until the first bytes arrive. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Loading(progress: Float) {
    Surface(shape = RoundedCornerShape(20.dp), color = GlassColor, contentColor = Color.White) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (progress > 0f) {
                CircularWavyProgressIndicator(progress = { progress }, color = Color.White, modifier = Modifier.size(48.dp))
            } else {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(48.dp))
            }
            Text(
                if (progress > 0f) "Full quality ${(progress * 100).toInt()}%" else "Getting full quality…",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun Note(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Surface(shape = RoundedCornerShape(20.dp), color = GlassColor, contentColor = Color.White) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/**
 * Pinch to zoom, drag to pan while zoomed, double tap to zoom in or out. One finger at 1× is left
 * alone so the pager can swipe.
 */
@Composable
private fun ZoomableImage(image: ImageBitmap, description: String, zoomable: Boolean, onZoomed: (Boolean) -> Unit) {
    var scale by remember(image) { mutableFloatStateOf(1f) }
    var offset by remember(image) { mutableStateOf(Offset.Zero) }
    LaunchedEffect(scale > 1f) { onZoomed(scale > 1f) }
    Image(
        image,
        contentDescription = description,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(image, zoomable) {
                if (!zoomable) return@pointerInput
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) {
                        scale = 1f
                        offset = Offset.Zero
                    } else {
                        scale = 2.5f
                    }
                })
            }
            .pointerInput(image, zoomable) {
                if (!zoomable) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                            val maxX = size.width * (scale - 1) / 2
                            val maxY = size.height * (scale - 1) / 2
                            val moved = offset + event.calculatePan()
                            offset = if (scale == 1f) Offset.Zero else Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    )
}

private fun share(context: Context, shot: GalleryShot) {
    val uri = shot.uri ?: return
    val send = Intent(Intent.ACTION_SEND)
        .setType(shot.mime)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null))
}

private fun play(context: Context, shot: GalleryShot) {
    val uri = shot.uri ?: return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, shot.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: ActivityNotFoundException) {
        share(context, shot) // No video player: let another app open it.
    }
}
