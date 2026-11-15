package app.farsnap.remote

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.SignalWifiStatusbarConnectedNoInternet4
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.farsnap.ui.common.GlassIconButton
import app.farsnap.ui.common.KeepScreenOn
import app.farsnap.ui.common.LightSystemBarIcons
import app.farsnap.ui.camera.CameraUi
import app.farsnap.ui.common.StatusPill
import app.farsnap.ui.common.linkColor
import app.farsnap.ui.common.linkLabel

/** [pairingLink] is a farsnap://pair link opened from outside (system camera, `make pair`). */
@Composable
fun RemoteScreen(onBack: () -> Unit, pairingLink: String? = null, vm: RemoteViewModel = viewModel()) {
    val status by vm.status.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(pairingLink) { pairingLink?.let(vm::onScanned) }
    LightSystemBarIcons()
    KeepScreenOn()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedContent(
            targetState = status,
            contentKey = { it::class },
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "remoteStatus",
        ) { s ->
            when (s) {
                RemoteStatus.Scanning -> ScanView(onScanned = vm::onScanned)
                is RemoteStatus.Connecting -> ConnectingView(s.step, onCancel = vm::scanAgain)
                is RemoteStatus.Failed -> FailedView(s.message, onRetry = vm::scanAgain)
                is RemoteStatus.Connected -> LiveView(vm, s.peerName, onBack = { vm.disconnect(); onBack() })
            }
        }
        if (status !is RemoteStatus.Connected) {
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
private fun ScanView(onScanned: (String) -> Boolean) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    var notFarsnap by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        if (granted) {
            QrScanner(onCode = { notFarsnap = !onScanned(it) }, modifier = Modifier.fillMaxSize())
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
                if (notFarsnap) "That's not a Farsnap code. Point at the code on the camera phone."
                else "On the other phone, tap Be the camera.",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (!granted) {
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.padding(top = 24.dp)) {
                    Text("Allow camera to scan")
                }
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
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LiveView(vm: RemoteViewModel, peerName: String, onBack: () -> Unit) {
    val frame by vm.preview.collectAsStateWithLifecycle()
    val camera by vm.camera.collectAsStateWithLifecycle()
    val captures by vm.captures.collectAsStateWithLifecycle()
    val stream by vm.stream.collectAsStateWithLifecycle()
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
        status = { StatusPill(linkLabel(peerName, stream), live = true, dotColor = linkColor(stream)) },
        bottomStart = { GlassIconButton(Icons.Rounded.LinkOff, "Disconnect", vm::scanAgain, Modifier.size(56.dp)) },
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            frame?.let {
                Image(it, contentDescription = "Live view from $peerName", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } ?: LoadingIndicator(Modifier.align(Alignment.Center), color = Color.White)
            Box(Modifier.fillMaxSize().alpha(flash.value).background(Color.White))
        }
    }
}
