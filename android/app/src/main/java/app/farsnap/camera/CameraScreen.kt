package app.farsnap.camera

import android.Manifest
import android.content.Intent
import android.content.res.ColorStateList
import android.widget.ProgressBar
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material.icons.rounded.WifiTetheringOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.farsnap.R
import app.farsnap.ui.camera.CameraTheme
import app.farsnap.ui.camera.CameraUi
import app.farsnap.ui.common.DimWhenIdle
import app.farsnap.ui.common.GlassIconButton
import app.farsnap.ui.common.KeepScreenOn
import app.farsnap.ui.common.LightSystemBarIcons
import app.farsnap.ui.common.StatusPill
import app.farsnap.ui.common.linkColor
import app.farsnap.ui.common.linkLabel
import app.farsnap.ui.permissions.CameraRoleNeeds
import app.farsnap.ui.permissions.PermissionRationale
import app.farsnap.ui.permissions.rememberPermissionGate

@Composable
fun CameraScreen(onBack: () -> Unit, onSwap: () -> Unit, vm: CameraViewModel = viewModel()) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.swapped.collect { onSwap() } }
    // Wi-Fi Direct and mic are optional: without them the QR works on a shared Wi-Fi and videos are silent.
    val permissions = rememberPermissionGate(CameraRoleNeeds, onSettled = vm::start)
    if (!permissions.settled) {
        PermissionRationale(
            permissions,
            title = stringResource(R.string.perm_camera_title),
            body = stringResource(R.string.perm_camera_body),
            notNow = stringResource(R.string.perm_go_back),
            onNotNow = onBack,
        )
        return
    }
    val cameraGranted = permissions.isGranted(Manifest.permission.CAMERA)
    LightSystemBarIcons()
    KeepScreenOn()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.setPaused(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.setPaused(false) }

    val pairing by vm.pairing.collectAsStateWithLifecycle()
    val camera by vm.camera.collectAsStateWithLifecycle()
    var sheetHidden by rememberSaveable { mutableStateOf(false) }

    DimWhenIdle(enabled = camera.dimScreen && pairing.peerName != null, awake = camera.countdown > 0) {
        Box(Modifier.fillMaxSize()) {
            val viewfinderAspect by vm.engine.previewAspect.collectAsStateWithLifecycle()
            CameraUi(
                state = camera,
                viewfinderAspect = viewfinderAspect,
                onSet = vm::apply,
                onFocus = vm::focus,
                onShutter = { vm.shutter() },
                onBack = onBack,
                status = {
                    val peer = pairing.peerName
                    val returning = pairing.reconnectingPeer
                    when {
                        peer == null && returning != null -> StatusPill("Waiting for $returning…", live = true, dotColor = Color(0xFFFFCC00))
                        peer != null -> StatusPill(
                            linkLabel("Connected to $peer", pairing.stream),
                            live = true,
                            dotColor = linkColor(pairing.stream),
                        )
                        sheetHidden -> GlassIconButton(Icons.Rounded.QrCode2, "Show QR code", { sheetHidden = false })
                    }
                },
                bottomStart = {
                    pairing.lastPhoto?.let { uri ->
                        GlassIconButton(Icons.Rounded.PhotoLibrary, "Open last photo", {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            )
                        }, Modifier.size(56.dp))
                    }
                },
                topStart = {
                    if (pairing.peerName != null && !camera.recording && !camera.sequenceRunning) {
                        Spacer(Modifier.width(8.dp))
                        GlassIconButton(Icons.Rounded.SwapHoriz, "Swap roles: make this phone the remote", vm::requestSwap)
                    }
                },
            ) {
                if (cameraGranted) {
                    CameraPreview(vm)
                } else {
                    val blocked = permissions.isBlocked(Manifest.permission.CAMERA)
                    PermissionMissing(blocked, onRequest = if (blocked) permissions::openSettings else permissions::request)
                }
            }

            // Starts hidden so the sheet slides up when the screen opens instead of popping in.
            val sheetVisible = remember { MutableTransitionState(false) }
            sheetVisible.targetState = pairing.peerName == null && pairing.reconnectingPeer == null && !sheetHidden
            AnimatedVisibility(
                visibleState = sheetVisible,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                CameraTheme { PairingSheet(pairing, onHide = { sheetHidden = true }) }
            }
        }
    }
}

@Composable
private fun CameraPreview(vm: CameraViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val engine = vm.engine
    var view by remember { mutableStateOf<PreviewView?>(null) }
    // Covers the viewfinder on first open and through extension restarts (which freeze the main thread), until
    // frames flow. Plain-camera restarts are quick and keep showing the live view instead.
    var covering by remember { mutableStateOf(true) }
    val ready by engine.ready.collectAsStateWithLifecycle()
    val switching by engine.switching.collectAsStateWithLifecycle()
    LaunchedEffect(switching) { if (switching) covering = true }
    DisposableEffect(lifecycleOwner, ready) {
        if (ready) engine.bindToLifecycle(lifecycleOwner)
        // Extension modes that can't feed ImageAnalysis stream a copy of this viewfinder instead.
        engine.previewBitmap = { view?.bitmap }
        onDispose {
            engine.previewBitmap = null
            if (ready) engine.unbind()
        }
    }
    DisposableEffect(view, lifecycleOwner) {
        val stream = view?.previewStreamState
        val observer = Observer<PreviewView.StreamState> {
            if (it == PreviewView.StreamState.STREAMING && !engine.switching.value) covering = false
        }
        stream?.observe(lifecycleOwner, observer)
        onDispose { stream?.removeObserver(observer) }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                PreviewView(it).apply {
                    // The box around us already has the photo's aspect ratio; FIT never crops the shot.
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                    controller = engine.controller
                    view = this
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        // Fades in faster than the engine's cover delay, so it's fully up before a restart blocks the main thread.
        AnimatedVisibility(
            visible = covering,
            enter = fadeIn(tween(120)),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            CameraLoading()
        }
    }
}

/**
 * Shown until frames arrive. Starting a camera extension blocks the main thread for about a second, so the
 * spinner is a platform ProgressBar: its animated drawable runs on the RenderThread and keeps turning.
 */
@Composable
private fun CameraLoading() {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = {
                ProgressBar(it).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(android.graphics.Color.WHITE)
                }
            },
            modifier = Modifier.size(40.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PairingSheet(state: PairingUiState, onHide: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconButton(onClick = onHide) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Hide QR code")
            }
            Text("Scan to connect", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "On the other phone, open Farsnap and tap Be the remote.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
            )
            Box(
                Modifier
                    .size(248.dp)
                    .background(Color.White, RoundedCornerShape(28.dp))
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(state.qr, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "qr") { qr ->
                    if (qr != null) {
                        Image(qr, contentDescription = "Pairing QR code", filterQuality = FilterQuality.None, modifier = Modifier.fillMaxSize())
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                    }
                }
            }
            state.code?.let { code ->
                Text(
                    "Or pick this phone under Nearby and enter",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
                Text(
                    code.chunked(3).joinToString(" "),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 2.sp,
                )
            }
            Spacer(Modifier.height(16.dp))
            NetworkRow(state)
        }
    }
}

@Composable
private fun NetworkRow(state: PairingUiState) {
    val (icon, text) = when {
        state.qr == null || state.directStarting -> Icons.Rounded.WifiTethering to "Starting direct Wi-Fi…"
        state.directNetwork != null -> Icons.Rounded.WifiTethering to "Direct Wi-Fi on · no router needed"
        else -> Icons.Rounded.WifiTetheringOff to "Direct Wi-Fi unavailable. Turn on Wi-Fi, or put both phones on the same Wi-Fi."
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PermissionMissing(blocked: Boolean, onRequest: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Farsnap needs the camera to be the camera phone.",
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onRequest, modifier = Modifier.padding(top = 16.dp)) {
            Text(stringResource(if (blocked) R.string.perm_open_settings else R.string.perm_allow_camera))
        }
    }
}
