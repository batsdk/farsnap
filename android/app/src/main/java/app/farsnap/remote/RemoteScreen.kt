package app.farsnap.remote

import android.Manifest
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.SignalWifiStatusbarConnectedNoInternet4
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.farsnap.R
import app.farsnap.ui.common.GlassIconButton
import app.farsnap.ui.common.KeepScreenOn
import app.farsnap.ui.common.LightSystemBarIcons
import app.farsnap.camera.CameraFormat
import app.farsnap.link.CameraState
import app.farsnap.link.KnownCamera
import app.farsnap.link.Lens
import app.farsnap.link.MediaKind
import app.farsnap.link.NearbyCamera
import app.farsnap.link.WifiDirectHost
import app.farsnap.ui.camera.CameraUi
import app.farsnap.ui.common.GlassColor
import app.farsnap.ui.common.StatusPill
import app.farsnap.ui.common.linkColor
import app.farsnap.ui.common.linkLabel
import app.farsnap.ui.gallery.Gallery
import app.farsnap.ui.gallery.LastShotButton
import app.farsnap.ui.permissions.PermissionRationale
import app.farsnap.ui.permissions.RemoteRoleNeeds
import app.farsnap.ui.permissions.rememberPermissionGate

/** [pairingLink] is a farsnap://pair link opened from outside (system camera, `make pair`). */
@Composable
fun RemoteScreen(onBack: () -> Unit, onSwap: () -> Unit, pairingLink: String? = null, vm: RemoteViewModel = viewModel()) {
    val status by vm.status.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.swapped.collect { onSwap() } }
    LaunchedEffect(pairingLink) { pairingLink?.let(vm::onScanned) }
    LightSystemBarIcons()
    KeepScreenOn()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedContent(
            targetState = status,
            // Connected and Reconnecting share the live view, so a drop doesn't flash the screen.
            contentKey = { if (it is RemoteStatus.Reconnecting) RemoteStatus.Connected::class else it::class },
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "remoteStatus",
        ) { s ->
            when (s) {
                RemoteStatus.Scanning -> ScanView(vm)
                is RemoteStatus.Connecting -> ConnectingView(s.step, onCancel = vm::scanAgain)
                is RemoteStatus.Failed -> FailedView(s.message, onRetry = vm::scanAgain)
                is RemoteStatus.Connected -> LiveView(vm, s.peerName, reconnecting = false, onBack = { vm.disconnect(); onBack() })
                is RemoteStatus.Reconnecting -> LiveView(vm, s.peerName, reconnecting = true, onBack = { vm.disconnect(); onBack() })
            }
        }
        if (status !is RemoteStatus.Connected && status !is RemoteStatus.Reconnecting) {
            GlassIconButton(
                Icons.AutoMirrored.Rounded.ArrowBack,
                "Back",
                onClick = { vm.disconnect(); onBack() },
                modifier = Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 136.dp))
    }
}

@Composable
private fun ScanView(vm: RemoteViewModel) {
    val known by vm.known.collectAsStateWithLifecycle()
    val permissions = rememberPermissionGate(RemoteRoleNeeds)
    if (!permissions.settled) {
        PermissionRationale(
            permissions,
            title = stringResource(R.string.perm_remote_title),
            body = stringResource(R.string.perm_remote_body),
            notNow = stringResource(R.string.perm_not_now),
            onNotNow = permissions::dismiss,
        )
        return
    }
    val granted = permissions.isGranted(Manifest.permission.CAMERA)
    val blocked = permissions.isBlocked(Manifest.permission.CAMERA)
    var notFarsnap by remember { mutableStateOf(false) }
    val nearby by vm.nearby.collectAsStateWithLifecycle()
    var codeFor by remember { mutableStateOf<NearbyCamera?>(null) }
    val wifiDirect = permissions.isGranted(WifiDirectHost.permission)
    DisposableEffect(wifiDirect) {
        vm.startDiscovery(wifiDirect)
        onDispose { vm.stopDiscovery() }
    }

    Box(Modifier.fillMaxSize()) {
        if (granted) {
            QrScanner(onCode = { notFarsnap = !vm.onScanned(it) }, modifier = Modifier.fillMaxSize())
            ScanOverlay()
        }
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 32.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "Scan the camera's QR code",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Text(
                when {
                    notFarsnap -> "That's not a Farsnap code. Point at the code on the camera phone."
                    nearby.isNotEmpty() -> "Or pick the camera phone below."
                    else -> "On the other phone, tap Be the camera."
                },
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (!granted) {
                Button(
                    onClick = if (blocked) permissions::openSettings else permissions::request,
                    modifier = Modifier.padding(top = 24.dp),
                ) {
                    Text(stringResource(if (blocked) R.string.perm_open_settings else R.string.perm_allow_scan))
                }
            }
            if (nearby.isNotEmpty()) NearbyCameras(nearby, onPick = { codeFor = it })
            if (known.isNotEmpty()) RecentCameras(known, onConnect = vm::connectKnown, onForget = vm::forget)
        }
    }
    codeFor?.let { camera ->
        CodeDialog(camera.name, onDismiss = { codeFor = null }, onConnect = { code ->
            codeFor = null
            vm.connectNearby(camera, code)
        })
    }
}

/** Cameras advertising nearby that this phone hasn't paired with yet; picking one asks for its code. */
@Composable
private fun NearbyCameras(cameras: List<NearbyCamera>, onPick: (NearbyCamera) -> Unit) {
    Column(Modifier.padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Nearby", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.7f))
        Row(
            Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            cameras.forEach { camera ->
                InputChip(
                    selected = false,
                    onClick = { onPick(camera) },
                    label = { Text(camera.name) },
                    leadingIcon = {
                        Icon(
                            if (camera.lanHosts.isNotEmpty()) Icons.Rounded.Wifi else Icons.Rounded.WifiTethering,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    colors = InputChipDefaults.inputChipColors(
                        containerColor = GlassColor,
                        labelColor = Color.White,
                        leadingIconColor = Color.White,
                    ),
                    border = null,
                    shape = CircleShape,
                    modifier = Modifier.height(44.dp),
                )
            }
        }
    }
}

/** The 6-digit code from the camera's pairing sheet stands in for the QR. */
@Composable
private fun CodeDialog(cameraName: String, onDismiss: () -> Unit, onConnect: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect to $cameraName") },
        text = {
            Column {
                Text("Enter the code shown under the QR code on the camera phone.")
                OutlinedTextField(
                    value = code,
                    onValueChange = { new -> code = new.filter(Char::isDigit).take(6) },
                    singleLine = true,
                    placeholder = { Text("000 000") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (code.length == 6) onConnect(code) }),
                    textStyle = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(top = 16.dp).fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConnect(code) }, enabled = code.length == 6) { Text("Connect") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Cameras paired before: one tap reconnects, no QR needed. */
@Composable
private fun RecentCameras(cameras: List<KnownCamera>, onConnect: (KnownCamera) -> Unit, onForget: (KnownCamera) -> Unit) {
    Column(Modifier.padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Or reconnect", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.7f))
        Row(
            Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            cameras.forEach { camera ->
                InputChip(
                    selected = false,
                    onClick = { onConnect(camera) },
                    label = { Text(camera.name) },
                    leadingIcon = { Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        IconButton(onClick = { onForget(camera) }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Forget ${camera.name}", modifier = Modifier.size(16.dp))
                        }
                    },
                    colors = InputChipDefaults.inputChipColors(
                        containerColor = GlassColor,
                        labelColor = Color.White,
                        leadingIconColor = Color.White,
                        trailingIconColor = Color.White,
                    ),
                    border = null,
                    shape = CircleShape,
                    modifier = Modifier.height(44.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectingView(step: String, onCancel: () -> Unit) {
    CenteredPanel {
        LoadingIndicator(Modifier.size(96.dp))
        Spacer(Modifier.height(24.dp))
        Text(step, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "If your phone asks to connect to a device, tap Connect.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        TextButton(onClick = onCancel, modifier = Modifier.padding(top = 16.dp)) { Text("Cancel") }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FailedView(message: String, onRetry: () -> Unit) {
    CenteredPanel {
        Surface(
            shape = MaterialShapes.Cookie7Sided.toShape(),
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.size(88.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.SignalWifiStatusbarConnectedNoInternet4, contentDescription = null, modifier = Modifier.size(40.dp))
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            message,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onRetry, modifier = Modifier.padding(top = 24.dp)) { Text("Scan again") }
    }
}

@Composable
private fun CenteredPanel(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LiveView(vm: RemoteViewModel, peerName: String, reconnecting: Boolean, onBack: () -> Unit) {
    // Stop the stream while this app is hidden; it resumes when it's visible again.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.setPreviewActive(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.setPreviewActive(true) }
    // Read only while drawing (see LivePreview): a new frame redraws the picture without recomposing the camera UI.
    val frame = vm.preview.collectAsStateWithLifecycle()
    val hasFrame by remember { derivedStateOf { frame.value != null } }
    val camera by vm.camera.collectAsStateWithLifecycle()
    val captures by vm.captures.collectAsStateWithLifecycle()
    val stream by vm.stream.collectAsStateWithLifecycle()
    val transfer by vm.transfer.collectAsStateWithLifecycle()
    val gallery by vm.gallery.collectAsStateWithLifecycle()
    var galleryOpen by rememberSaveable { mutableStateOf(false) }
    val flash = remember { Animatable(0f) }
    LaunchedEffect(captures) {
        if (captures > 0) {
            flash.snapTo(0.7f)
            flash.animateTo(0f, tween(350))
        }
    }

    CameraUi(
        state = camera,
        onSet = vm::set,
        onFocus = vm::focus,
        onShutter = vm::shutter,
        onBack = onBack,
        status = {
            if (reconnecting) StatusPill("Reconnecting to $peerName…", live = true, dotColor = Color(0xFFFFCC00))
            else StatusPill(linkLabel(peerName, stream), live = true, dotColor = linkColor(stream))
            if (!reconnecting) CameraHealth(camera, Modifier.padding(top = 8.dp))
            transfer?.let {
                val what = if (it.kind == MediaKind.VIDEO) "video" else "photo"
                StatusPill("Receiving $what ${it.percent}%", Modifier.padding(top = 8.dp))
            }
        },
        bottomStart = {
            // Two 48 dp buttons still fit beside the shutter on a 360 dp wide phone.
            val last = gallery.lastOrNull()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton(Icons.Rounded.LinkOff, "Disconnect", vm::scanAgain, Modifier.size(if (last == null) 56.dp else 48.dp))
                if (last != null) LastShotButton(last, onClick = { galleryOpen = true })
            }
        },
        topStart = {
            if (!reconnecting && !camera.recording && !camera.sequenceRunning) {
                Spacer(Modifier.width(8.dp))
                GlassIconButton(Icons.Rounded.SwapHoriz, "Swap roles: make this phone the camera", vm::swapRoles)
            }
        },
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (hasFrame) {
                // Stream frames are never mirrored; flip here so the remote shows what will be saved.
                LivePreview(frame, mirrored = camera.lens == Lens.FRONT && camera.mirror, "Live view from $peerName")
            } else {
                LoadingIndicator(Modifier.align(Alignment.Center), color = Color.White)
            }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = flash.value }.background(Color.White))
            when {
                reconnecting -> LiveOverlay("Reconnecting…", "Keep both phones close. This usually takes a few seconds.", busy = true)
                camera.paused -> LiveOverlay("Camera phone is paused", "It's in a call or showing another app. It'll come back on its own.")
            }
        }
    }
    if (galleryOpen) Gallery(gallery, onClose = { galleryOpen = false }, onFetch = vm::fetch)
}

/**
 * Draws the newest frame upright, filling the box like ContentScale.Crop. [frame] is read in the draw phase,
 * so each frame (up to 30 a second) only redraws this canvas.
 */
@Composable
private fun LivePreview(frame: State<LiveFrame?>, mirrored: Boolean, description: String) {
    Canvas(Modifier.fillMaxSize().clipToBounds(), contentDescription = description) {
        val f = frame.value ?: return@Canvas
        val image = f.image
        val sideways = f.rotation % 180 != 0
        val upright = if (sideways) image.height to image.width else image.width to image.height
        val fill = maxOf(size.width / upright.first, size.height / upright.second)
        translate(center.x, center.y) {
            scale(if (mirrored) -fill else fill, fill, pivot = Offset.Zero) {
                rotate(f.rotation.toFloat(), pivot = Offset.Zero) {
                    drawImage(image, Offset(-image.width / 2f, -image.height / 2f))
                }
            }
        }
    }
}

/** Camera phone battery and free space, so nobody has to walk over to check. Amber when running low. */
@Composable
private fun CameraHealth(state: CameraState, modifier: Modifier = Modifier) {
    if (state.battery < 0 && state.freeBytes < 0) return
    val lowBattery = state.battery in 0..CameraFormat.LOW_BATTERY && !state.charging
    val lowStorage = state.freeBytes in 0 until CameraFormat.LOW_STORAGE_BYTES
    Surface(modifier = modifier, shape = CircleShape, color = GlassColor, contentColor = Color.White) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.battery >= 0) {
                val tint = if (lowBattery) Warning else Color.White
                Icon(
                    when {
                        state.charging -> Icons.Rounded.BatteryChargingFull
                        lowBattery -> Icons.Rounded.BatteryAlert
                        else -> Icons.Rounded.BatteryFull
                    },
                    contentDescription = "Camera phone battery",
                    tint = tint,
                    modifier = Modifier.size(16.dp),
                )
                Text("${state.battery}%", style = MaterialTheme.typography.labelMedium, color = tint)
            }
            if (state.freeBytes >= 0) {
                val tint = if (lowStorage) Warning else Color.White
                Icon(Icons.Rounded.SdCard, contentDescription = "Camera phone storage", tint = tint, modifier = Modifier.size(16.dp))
                Text(CameraFormat.storage(state.freeBytes) + " free", style = MaterialTheme.typography.labelMedium, color = tint)
            }
        }
    }
}

private val Warning = Color(0xFFFFCC00)

/** Dims the frozen last frame and explains why the preview isn't moving. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LiveOverlay(title: String, body: String, busy: Boolean = false) {
    Column(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (busy) LoadingIndicator(Modifier.size(64.dp), color = Color.White)
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
